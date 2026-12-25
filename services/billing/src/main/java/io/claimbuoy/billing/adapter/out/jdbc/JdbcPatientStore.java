package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.CoverageRules;
import io.claimbuoy.billing.application.PatientStore;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Coverage.Relationship;
import io.claimbuoy.billing.domain.Coverage.Subscriber;
import io.claimbuoy.billing.domain.Coverage.Terms;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.billing.domain.Patient.Address;
import io.claimbuoy.billing.domain.Patient.Details;
import io.claimbuoy.billing.domain.Patient.Estimate;
import io.claimbuoy.billing.domain.Patient.Name;
import io.claimbuoy.billing.domain.Patient.Sex;
import io.claimbuoy.billing.domain.Patient.Status;
import io.claimbuoy.platform.crypto.BlindIndex;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPatientStore implements PatientStore {

  private static final int MOST_FOUND = 50;
  private static final String FOUND =
      """
      select patient.id, practice.id as practice_id, practice.code as practice_code, number,
             first_name_enc, last_name_enc, birth_year, patient.status
        from practice join patient on patient.practice_id = practice.id
       where (cast(:practice as uuid) is null or practice.id = cast(:practice as uuid)) and\s""";
  private static final String COVERAGE =
      """
      id, practice_id, patient_id, payer_id, order_no, relationship, member_id_enc, subscriber_enc,
      lower(effective) as first_day, upper(effective) - 1 as last_day, status, version
      """;

  private final JdbcClient database;
  private final PersonalData personal;
  private final BlindIndex index;

  JdbcPatientStore(JdbcClient database, PersonalData personal, BlindIndex index) {
    this.database = database;
    this.personal = personal;
    this.index = index;
  }

  @Override
  public List<Found> same(
      UUID practice, String lastName, LocalDate birthDate, List<Terms> coverages) {
    return found(
        """
        patient.id in (
          select id from patient where practice_id = :practice and name_dob_bidx = :person
          union
          select patient_id
            from coverage join unnest(:payers::uuid[], :members::bytea[]) as given (payer, member)
              on payer_id = given.payer and member_id_bidx = given.member
           where coverage.practice_id = :practice)
        """,
        practice,
        Map.of(
            "person", person(lastName, birthDate),
            "payers", coverages.stream().map(Terms::payerId).toArray(UUID[]::new),
            "members", coverages.stream().map(this::member).toArray(byte[][]::new)));
  }

  @Override
  public Patient add(UUID practice, Details details, String because) {
    record Place(UUID id, String number) {}
    UUID tenant = TenantContext.require().tenant();
    Place place =
        database
            .sql(
                """
                insert into patient_counter as counter (practice_id, tenant_id, last)
                values (:practice, :tenant, 1)
                on conflict (practice_id) do update set last = counter.last + 1
                returning uuidv7() as id, 'P' || lpad(last::text, 8, '0') as number
                """)
            .param("practice", practice)
            .param("tenant", tenant)
            .query(Place.class)
            .single();
    database
        .sql(
            """
            insert into patient
              (id, tenant_id, practice_id, number, first_name_enc, last_name_enc, birth_date_enc,
               birth_year, sex_code, address_enc, phone_enc, email_enc, guarantor_enc,
               registered_because_enc, name_dob_bidx, created_by)
            values (:id, :tenant, :practice, :number, :firstName, :lastName, :birthDate,
                    :birthYear, :sex, :address, :phone, :email, :guarantor, :because, :person, :actor)
            """)
        .param("id", place.id())
        .param("tenant", tenant)
        .param("practice", practice)
        .param("number", place.number())
        .param("actor", TenantContext.require().actor())
        .param(
            "because",
            personal.seal(PersonalData.REGISTERED_BECAUSE, place.id(), because),
            Types.BINARY)
        .params(columns(place.id(), details))
        .update();
    return find(place.id()).orElseThrow();
  }

  @Override
  public Optional<Patient> find(UUID id) {
    return database
        .sql(
            """
            select patient.*, practice.code as practice_code
              from patient join practice on practice.id = practice_id where patient.id = :id
            """)
        .param("id", id)
        .query((row, number) -> patient(row))
        .optional();
  }

  @Override
  public Patient save(Patient patient) {
    Estimate estimate = patient.estimate();
    int saved =
        database
            .sql(
                """
                update patient
                   set first_name_enc = :firstName, last_name_enc = :lastName,
                       birth_date_enc = :birthDate, birth_year = :birthYear, sex_code = :sex,
                       address_enc = :address, phone_enc = :phone, email_enc = :email,
                       guarantor_enc = :guarantor, name_dob_bidx = :person,
                       estimate_cents = :cents, estimate_date = :on, status = :status,
                       version = version + 1
                 where id = :id and version = :version
                """)
            .param("id", patient.id())
            .param("version", patient.version())
            .param("status", patient.status().name())
            .param("cents", estimate == null ? null : estimate.cents())
            .param("on", estimate == null ? null : estimate.on())
            .params(columns(patient.id(), patient.details()))
            .update();
    if (saved == 0) {
      throw new OptimisticLockingFailureException("the patient was changed");
    }
    return new Patient(
        patient.id(),
        patient.practiceId(),
        patient.practiceCode(),
        patient.number(),
        patient.details(),
        estimate,
        patient.status(),
        patient.registeredBecause(),
        patient.version() + 1);
  }

  @Override
  public List<Found> byNumber(UUID practice, String number) {
    return found("number = :number", practice, Map.of("number", number));
  }

  @Override
  public List<Found> byMember(UUID practice, String memberId) {
    return found(
        """
        patient.id in (
          select patient_id from coverage join practice own on own.id = coverage.practice_id
           where member_id_bidx = :member)
        """,
        practice,
        Map.of("member", index.of("coverage.member", memberId)));
  }

  @Override
  public List<Found> byNameAndBirth(UUID practice, String lastName, LocalDate birthDate) {
    return found(
        "name_dob_bidx = :person", practice, Map.of("person", person(lastName, birthDate)));
  }

  @Override
  public List<Coverage> coverages(UUID patient) {
    return database
        .sql(
            "select "
                + COVERAGE
                + " from coverage where patient_id = :patient"
                + " order by lower(effective) desc, order_no, id limit 100")
        .param("patient", patient)
        .query((row, number) -> coverage(row))
        .list();
  }

  @Override
  public Optional<Coverage> coverage(UUID id) {
    return database
        .sql("select " + COVERAGE + " from coverage where id = :id")
        .param("id", id)
        .query((row, number) -> coverage(row))
        .optional();
  }

  @Override
  public List<Coverage> addCoverages(Patient patient, List<Terms> wanted) {
    if (wanted.isEmpty()) {
      return List.of();
    }
    List<UUID> ids =
        database
            .sql("select uuidv7() from generate_series(1, 1000) limit :rows")
            .param("rows", wanted.size())
            .query(UUID.class)
            .list();
    List<Coverage> added =
        IntStream.range(0, wanted.size())
            .mapToObj(
                at ->
                    new Coverage(
                        ids.get(at),
                        patient.practiceId(),
                        patient.id(),
                        wanted.get(at),
                        Status.ACTIVE,
                        0))
            .toList();
    whileOrdersAreOnce(
        patient.id(),
        "#/order",
        () ->
            database
                .sql(
                    """
                    insert into coverage
                      (id, tenant_id, practice_id, patient_id, payer_id, order_no, relationship,
                       member_id_enc, member_id_bidx, subscriber_enc, effective, created_by)
                    select id, :tenant, :practice, :patient, payer, order_no, relationship, member,
                           bidx, subscriber, daterange(first, last, '[]'), :actor
                      from unnest(:ids::uuid[], :payers::uuid[], :orders::int[],
                                  :relationships::text[], :members::bytea[], :indexes::bytea[],
                                  :subscribers::bytea[], :firsts::date[], :lasts::date[])
                        as given (id, payer, order_no, relationship, member, bidx, subscriber,
                                  first, last)
                    """)
                .param("tenant", TenantContext.require().tenant())
                .param("practice", patient.practiceId())
                .param("patient", patient.id())
                .param("actor", TenantContext.require().actor())
                .param("ids", ids.toArray(UUID[]::new))
                .param("payers", wanted.stream().map(Terms::payerId).toArray(UUID[]::new))
                .param("orders", wanted.stream().map(Terms::order).toArray(Integer[]::new))
                .param(
                    "relationships",
                    wanted.stream()
                        .map(terms -> terms.relationship().name())
                        .toArray(String[]::new))
                .param("members", added.stream().map(this::sealedMember).toArray(byte[][]::new))
                .param("indexes", wanted.stream().map(this::member).toArray(byte[][]::new))
                .param(
                    "subscribers",
                    added.stream().map(this::sealedSubscriber).toArray(byte[][]::new))
                .param(
                    "firsts",
                    wanted.stream()
                        .map(terms -> terms.effective().first().toString())
                        .toArray(String[]::new))
                .param(
                    "lasts",
                    wanted.stream()
                        .map(terms -> Objects.toString(terms.effective().last(), null))
                        .toArray(String[]::new))
                .update());
    return added;
  }

  @Override
  public Coverage save(Coverage coverage) {
    Terms terms = coverage.terms();
    int saved =
        whileOrdersAreOnce(
            coverage.patientId(),
            "#/content/order",
            () ->
                database
                    .sql(
                        """
                        update coverage
                           set payer_id = :payer, order_no = :order, relationship = :relationship,
                               member_id_enc = :member, member_id_bidx = :index,
                               subscriber_enc = :subscriber,
                               effective = daterange(:first, :last, '[]'), status = :status,
                               version = version + 1
                         where id = :id and version = :version
                        """)
                    .param("id", coverage.id())
                    .param("version", coverage.version())
                    .param("payer", terms.payerId())
                    .param("order", terms.order())
                    .param("relationship", terms.relationship().name())
                    .param("member", sealedMember(coverage))
                    .param("index", member(terms))
                    .param("subscriber", sealedSubscriber(coverage), Types.BINARY)
                    .param("first", terms.effective().first())
                    .param("last", terms.effective().last())
                    .param("status", coverage.status().name())
                    .update());
    if (saved == 0) {
      throw new OptimisticLockingFailureException("the coverage was changed");
    }
    return new Coverage(
        coverage.id(),
        coverage.practiceId(),
        coverage.patientId(),
        terms,
        coverage.status(),
        coverage.version() + 1);
  }

  @Override
  public List<List<UUID>> equal() {
    return database
        .sql(
            """
            select array_agg(id order by id) from patient where status = 'ACTIVE'
             group by practice_id, name_dob_bidx having count(*) > 1 order by min(id::text) limit 100
            """)
        .query((row, number) -> List.of((UUID[]) row.getArray(1).getArray()))
        .list();
  }

  private List<Found> found(String condition, UUID practice, Map<String, ?> values) {
    return database
        .sql(FOUND + condition + " order by patient.id desc limit :most")
        .param("most", MOST_FOUND)
        .param("practice", practice, Types.OTHER)
        .params(values)
        .query(
            (row, number) -> {
              UUID id = row.getObject("id", UUID.class);
              return new Found(
                  id,
                  row.getObject("practice_id", UUID.class),
                  row.getString("practice_code"),
                  row.getString("number"),
                  name(row, id),
                  row.getInt("birth_year"),
                  Status.valueOf(row.getString("status")));
            })
        .list();
  }

  private <T> T whileOrdersAreOnce(UUID patient, String order, Supplier<T> write) {
    database
        .sql("select id from patient where id = :id for no key update")
        .param("id", patient)
        .query(UUID.class)
        .single();
    try {
      return write.get();
    } catch (DataIntegrityViolationException refused) {
      if (!Problems.violates(refused, "coverage_order_once")) {
        throw refused;
      }
      throw Problems.faults(
          "coverage-overlaps",
          CoverageRules.TAKEN,
          List.of(new Problems.Fault(order, CoverageRules.TAKEN)));
    }
  }

  private Map<String, Object> columns(UUID id, Details details) {
    Map<String, Object> columns = new HashMap<>();
    columns.put("firstName", personal.seal(PersonalData.FIRST_NAME, id, details.name().first()));
    columns.put("lastName", personal.seal(PersonalData.LAST_NAME, id, details.name().last()));
    columns.put("birthDate", personal.seal(PersonalData.BIRTH_DATE, id, details.birthDate()));
    columns.put("birthYear", details.birthDate().getYear());
    columns.put("sex", details.sex().name());
    columns.put("address", personal.seal(PersonalData.ADDRESS, id, details.address()));
    columns.put("phone", personal.seal(PersonalData.PHONE, id, details.phone()));
    columns.put("email", personal.seal(PersonalData.EMAIL, id, details.email()));
    columns.put("guarantor", personal.seal(PersonalData.GUARANTOR, id, details.guarantor()));
    columns.put("person", person(details.name().last(), details.birthDate()));
    return columns;
  }

  private byte[] person(String lastName, LocalDate birthDate) {
    return index.of("patient.name-dob", lastName, birthDate.toString());
  }

  private byte[] member(Terms terms) {
    return index.of("coverage.member", terms.memberId());
  }

  private byte[] sealedMember(Coverage coverage) {
    return personal.seal(PersonalData.MEMBER_ID, coverage.id(), coverage.terms().memberId());
  }

  private byte[] sealedSubscriber(Coverage coverage) {
    return personal.seal(PersonalData.SUBSCRIBER, coverage.id(), coverage.terms().subscriber());
  }

  private Name name(ResultSet row, UUID id) throws SQLException {
    return new Name(
        personal.open(PersonalData.FIRST_NAME, id, row.getBytes("first_name_enc"), String.class),
        personal.open(PersonalData.LAST_NAME, id, row.getBytes("last_name_enc"), String.class));
  }

  private Patient patient(ResultSet row) throws SQLException {
    UUID id = row.getObject("id", UUID.class);
    LocalDate estimated = row.getObject("estimate_date", LocalDate.class);
    return new Patient(
        id,
        row.getObject("practice_id", UUID.class),
        row.getString("practice_code"),
        row.getString("number"),
        new Details(
            name(row, id),
            personal.open(
                PersonalData.BIRTH_DATE, id, row.getBytes("birth_date_enc"), LocalDate.class),
            Sex.valueOf(row.getString("sex_code")),
            personal.open(PersonalData.ADDRESS, id, row.getBytes("address_enc"), Address.class),
            personal.open(PersonalData.PHONE, id, row.getBytes("phone_enc"), String.class),
            personal.open(PersonalData.EMAIL, id, row.getBytes("email_enc"), String.class),
            personal.open(PersonalData.GUARANTOR, id, row.getBytes("guarantor_enc"), Name.class)),
        estimated == null ? null : new Estimate(row.getLong("estimate_cents"), estimated),
        Status.valueOf(row.getString("status")),
        personal.open(
            PersonalData.REGISTERED_BECAUSE,
            id,
            row.getBytes("registered_because_enc"),
            String.class),
        row.getInt("version"));
  }

  private Coverage coverage(ResultSet row) throws SQLException {
    UUID id = row.getObject("id", UUID.class);
    return new Coverage(
        id,
        row.getObject("practice_id", UUID.class),
        row.getObject("patient_id", UUID.class),
        new Terms(
            row.getObject("payer_id", UUID.class),
            row.getInt("order_no"),
            Relationship.valueOf(row.getString("relationship")),
            personal.open(PersonalData.MEMBER_ID, id, row.getBytes("member_id_enc"), String.class),
            personal.open(
                PersonalData.SUBSCRIBER, id, row.getBytes("subscriber_enc"), Subscriber.class),
            new Days(
                row.getObject("first_day", LocalDate.class),
                row.getObject("last_day", LocalDate.class))),
        Status.valueOf(row.getString("status")),
        row.getInt("version"));
  }
}
