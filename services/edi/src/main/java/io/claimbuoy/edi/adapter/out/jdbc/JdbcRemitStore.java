package io.claimbuoy.edi.adapter.out.jdbc;

import io.claimbuoy.edi.application.RemitCheck.Original;
import io.claimbuoy.edi.application.RemitItem;
import io.claimbuoy.edi.application.RemitItems.SetKey;
import io.claimbuoy.edi.application.RemitStore;
import io.claimbuoy.edi.domain.RemitIssue;
import io.claimbuoy.edi.domain.Remittance;
import io.claimbuoy.edi.domain.Remittance.State;
import io.claimbuoy.edi.domain.RemittanceClaim;
import io.claimbuoy.platform.crypto.FieldCipher;
import io.claimbuoy.platform.crypto.SealedColumn;
import io.claimbuoy.platform.crypto.SensitiveStringConverter;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.x12.X12Event.Adjustment;
import io.claimbuoy.x12.X12Event.ProviderAdjustment;
import io.claimbuoy.x12.X12Event.RemitClaim;
import io.claimbuoy.x12.X12Event.RemitHeader;
import io.claimbuoy.x12.X12Event.RemitLine;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcRemitStore implements RemitStore {

  private static final int MOST_SETS = 200_000;
  private static final String CLAIMS =
      """
      select claim.id, claim.names_enc,
             jsonb_build_object(
               'remittanceId', claim.remittance_id, 'practiceId', claim.practice_id,
               'position', claim.position, 'pcn', claim.pcn, 'payerClaimNumber', claim.pccn,
               'status', claim.status_code, 'chargeCents', claim.charge_cents,
               'paidCents', claim.paid_cents, 'patientCents', claim.patient_resp_cents,
               'serviceFrom', claim.service_from, 'held', claim.held,
               'issues', coalesce((
                 select jsonb_agg(jsonb_build_object(
                          'code', code, 'line', line_no, 'expectedCents', expected_cents,
                          'foundCents', found_cents) order by line_no nulls last, id)
                   from remit_issue issue where issue.remit_claim_id = claim.id), '[]'),
               'adjustments', coalesce(adjusted.by_line -> '0', '[]'),
               'lines', coalesce((
                 select jsonb_agg(jsonb_build_object(
                          'lineNumber', line_no, 'lineRef', line_ref, 'code', code,
                          'modifiers', modifiers, 'serviceDate', service_date,
                          'chargeCents', charge_cents, 'paidCents', paid_cents, 'units', units,
                          'remarks', remarks,
                          'adjustments', coalesce(adjusted.by_line -> line_no::text, '[]'))
                          order by line_no)
                   from remit_line line where line.remit_claim_id = claim.id), '[]'))::text as content
        from remit_claim claim
        left join lateral (
          select jsonb_object_agg(line, entries) as by_line
            from (select coalesce(line_no, 0) as line,
                         jsonb_agg(jsonb_build_object(
                           'group', group_code, 'reason', reason_code, 'amountCents', amount_cents,
                           'quantity', quantity) order by place) as entries
                    from remit_adjustment entry where entry.remit_claim_id = claim.id
                   group by 1) lines) adjusted on true
       where claim.remittance_id = :remittance and claim.position > :after
       order by claim.position
      """;

  private record HeaderRow(
      int place,
      UUID set_id,
      String payer_name,
      String payer_code,
      String payee_name,
      String payee_npi,
      String trace_no,
      LocalDate payment_date,
      String method,
      long total_cents) {}

  private record ClaimRow(
      UUID id,
      int place,
      int position,
      String pcn,
      String pccn,
      String status_code,
      long charge_cents,
      long paid_cents,
      long patient_cents,
      String names,
      LocalDate service_from,
      boolean held) {}

  private record LineRow(
      UUID claim,
      int place,
      int line_no,
      String code,
      List<String> modifiers,
      long charge_cents,
      long paid_cents,
      BigDecimal units,
      String line_ref,
      LocalDate service_date,
      List<String> remarks) {}

  private record AdjustmentRow(
      UUID claim,
      int place,
      int no,
      Integer line_no,
      String group_code,
      String reason_code,
      long amount_cents,
      BigDecimal quantity) {}

  private record ProviderRow(
      int place, String reason, String reference, LocalDate period_end, long amount_cents) {}

  private record IssueRow(
      int place,
      UUID claim,
      String level,
      Integer line_no,
      String code,
      Long expected_cents,
      Long found_cents) {}

  private record DecisionRow(
      UUID id,
      long claims_cents,
      long provider_cents,
      int claims,
      int held,
      String state,
      String reason,
      UUID twin) {}

  private final JdbcClient database;
  private final JsonMapper json;
  private final FieldCipher cipher;
  private final SealedColumn names;
  private final SensitiveStringConverter bytes = new SensitiveStringConverter();

  JdbcRemitStore(
      JdbcClient database, JsonMapper json, FieldCipher cipher, SealedColumn remitNames) {
    this.database = database;
    this.json = json;
    this.cipher = cipher;
    this.names = remitNames;
  }

  @Override
  public Map<SetKey, UUID> sets(UUID file) {
    List<Map.Entry<SetKey, UUID>> sets =
        database
            .sql(
                """
            select one.id, envelope.control_no, one.group_control, one.set_control
              from transaction_set one join interchange envelope on envelope.id = one.interchange_id
             where envelope.raw_file_id = :file and one.type = '835' and one.state = 'ACCEPTED'
             limit :most
            """)
            .param("file", file)
            .param("most", MOST_SETS + 1)
            .query(
                (row, number) ->
                    Map.entry(
                        new SetKey(
                            row.getInt("control_no"),
                            row.getInt("group_control"),
                            row.getString("set_control")),
                        row.getObject("id", UUID.class)))
            .list();
    if (sets.size() > MOST_SETS) {
      throw new IllegalStateException("more than " + MOST_SETS + " payments in file " + file);
    }
    return sets.stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  @Override
  public void start(UUID file, List<RemitItem.Start> remittances) {
    database
        .sql(
            """
            insert into remittance
              (tenant_id, practice_id, raw_file_id, transaction_set_id, place, partner_id, payer_id,
               payer_name, payer_code, payee_name, payee_npi, trace_no, payment_date, method,
               total_cents, received_at, state_at)
            select :tenant,
                   (select (array_agg(practice_id))[1] from practice_ref
                     where npi = given.payee_npi having count(*) = 1),
                   file.id, given.set_id, given.place, file.partner_id,
                   case when given.payer_code = '' and cardinality(partner.payer_ids) = 1
                     then partner.payer_ids[1]
                     else (select (array_agg(payer_id))[1] from payer_ref
                            where payer_id = any (partner.payer_ids)
                              and electronic_id = given.payer_code having count(*) = 1) end,
                   given.payer_name, given.payer_code, given.payee_name, given.payee_npi,
                   given.trace_no, given.payment_date, given.method, given.total_cents,
                   file.received_at, now()
              from jsonb_to_recordset(cast(:rows as jsonb)) as given
                     (place integer, set_id uuid, payer_name text, payer_code text, payee_name text,
                      payee_npi text, trace_no text, payment_date date, method text,
                      total_cents bigint)
              join raw_file file on file.id = :file
              join partner on partner.id = file.partner_id
             order by given.place
            """)
        .param("tenant", tenant())
        .param("file", file)
        .param("rows", json.writeValueAsString(remittances.stream().map(this::row).toList()))
        .update();
  }

  private HeaderRow row(RemitItem.Start start) {
    RemitHeader header = start.header();
    return new HeaderRow(
        start.place(),
        start.set(),
        header.payerName(),
        header.payerCode(),
        header.payeeName(),
        header.payeeId(),
        header.trace(),
        header.paymentDate(),
        header.method(),
        header.paidCents());
  }

  @Override
  public void add(UUID file, List<NewClaim> claims, List<RemitItem.Entries> entries) {
    List<LineRow> lines = new ArrayList<>();
    List<AdjustmentRow> adjustments = new ArrayList<>();
    for (NewClaim one : claims) {
      RemitClaim claim = one.item().claim();
      List<AdjustmentRow> own = new ArrayList<>();
      claim.adjustments().forEach(entry -> own.add(row(one, own.size() + 1, null, entry)));
      for (int at = 0; at < claim.lines().size(); at++) {
        int number = at + 1;
        RemitLine line = claim.lines().get(at);
        lines.add(row(one, number, line));
        line.adjustments().forEach(entry -> own.add(row(one, own.size() + 1, number, entry)));
      }
      adjustments.addAll(own);
    }
    database
        .sql(
            """
            with owner as (
              select id, place, practice_id from remittance where raw_file_id = :file),
            claims as (
              insert into remit_claim
                (id, tenant_id, practice_id, remittance_id, position, pcn, pccn, status_code,
                 charge_cents, paid_cents, patient_resp_cents, names_enc, service_from, held)
              select given.id, :tenant, owner.practice_id, owner.id, position, pcn, pccn,
                     status_code, charge_cents, paid_cents, patient_cents, decode(names, 'base64'),
                     service_from, held
                from jsonb_to_recordset(cast(:claims as jsonb)) as given
                       (id uuid, place integer, position integer, pcn text, pccn text,
                        status_code text, charge_cents bigint, paid_cents bigint,
                        patient_cents bigint, names text, service_from date, held boolean)
                join owner using (place)),
            lines as (
              insert into remit_line
                (remit_claim_id, line_no, tenant_id, practice_id, code, modifiers, charge_cents,
                 paid_cents, units, line_ref, service_date, remarks)
              select claim, line_no, :tenant, owner.practice_id, code, modifiers, charge_cents,
                     paid_cents, units, line_ref, service_date, remarks
                from jsonb_to_recordset(cast(:lines as jsonb)) as given
                       (claim uuid, place integer, line_no smallint, code text, modifiers text[],
                        charge_cents bigint, paid_cents bigint, units numeric, line_ref text,
                        service_date date, remarks text[])
                join owner using (place)),
            entries as (
              insert into remit_adjustment
                (remit_claim_id, place, tenant_id, practice_id, line_no, group_code, reason_code,
                 amount_cents, quantity)
              select claim, given.no, :tenant, owner.practice_id, line_no, group_code, reason_code,
                     amount_cents, quantity
                from jsonb_to_recordset(cast(:adjustments as jsonb)) as given
                       (claim uuid, place integer, no smallint, line_no smallint, group_code text,
                        reason_code text, amount_cents bigint, quantity numeric)
                join owner using (place))
            insert into remit_provider_adjustment
              (tenant_id, practice_id, remittance_id, reason, reference, fiscal_period_end,
               amount_cents)
            select :tenant, owner.practice_id, owner.id, reason, reference, period_end, amount_cents
              from jsonb_to_recordset(cast(:providers as jsonb)) as given
                     (place integer, reason text, reference text, period_end date,
                      amount_cents bigint)
              join owner using (place)
            """)
        .param("tenant", tenant())
        .param("file", file)
        .param("claims", json.writeValueAsString(claims.stream().map(this::row).toList()))
        .param("lines", json.writeValueAsString(lines))
        .param("adjustments", json.writeValueAsString(adjustments))
        .param(
            "providers",
            json.writeValueAsString(entries.stream().flatMap(JdbcRemitStore::rows).toList()))
        .update();
  }

  private ClaimRow row(NewClaim one) {
    RemitClaim claim = one.item().claim();
    return new ClaimRow(
        one.id(),
        one.item().place(),
        claim.position(),
        claim.patientControlNumber(),
        given(claim.payerClaimNumber()),
        claim.status(),
        claim.chargeCents(),
        claim.paidCents(),
        claim.patientCents(),
        sealed(one.id(), claim),
        claim.lines().stream()
            .map(RemitLine::serviceDate)
            .filter(Objects::nonNull)
            .min(LocalDate::compareTo)
            .orElse(null),
        one.held());
  }

  private String sealed(UUID id, RemitClaim claim) {
    String name =
        Stream.of(claim.patientLastName(), claim.patientFirstName())
            .filter(Predicate.not(String::isEmpty))
            .collect(Collectors.joining(", "));
    return name.isEmpty()
        ? null
        : Base64.getEncoder()
            .encodeToString(bytes.convertToDatabaseColumn(cipher.seal(names, id, name)));
  }

  private static LineRow row(NewClaim claim, int number, RemitLine line) {
    return new LineRow(
        claim.id(),
        claim.item().place(),
        number,
        line.code(),
        line.modifiers(),
        line.chargeCents(),
        line.paidCents(),
        number(line.paidUnits()),
        given(line.lineId()),
        line.serviceDate(),
        line.remarks());
  }

  private static AdjustmentRow row(NewClaim claim, int no, Integer line, Adjustment entry) {
    return new AdjustmentRow(
        claim.id(),
        claim.item().place(),
        no,
        line,
        entry.group(),
        entry.reason(),
        entry.cents(),
        number(entry.quantity()));
  }

  private static Stream<ProviderRow> rows(RemitItem.Entries given) {
    return given.entries().stream()
        .map(
            (ProviderAdjustment entry) ->
                new ProviderRow(
                    given.place(),
                    entry.reason(),
                    given(entry.reference()),
                    given.periodEnd(),
                    entry.cents()));
  }

  private static String given(String text) {
    return text == null || text.isEmpty() ? null : text;
  }

  private static BigDecimal number(String text) {
    return given(text) == null ? null : new BigDecimal(text);
  }

  @Override
  public List<Original> originals(List<UUID> reversals) {
    return database
        .sql(
            """
            select reversal.id, coalesce(parts.patient_cents, 0) as patient_cents,
                   coalesce(parts.lines, '[]')::text as lines
              from remit_claim reversal
              join remittance paid on paid.id = reversal.remittance_id
              join lateral (
                select earlier.id
                  from remit_claim earlier
                  join remittance source on source.id = earlier.remittance_id
                 where earlier.tenant_id = :tenant
                   and (earlier.pccn = reversal.pccn or earlier.pcn = reversal.pcn)
                   and earlier.status_code <> '22' and earlier.paid_cents = -reversal.paid_cents
                   and source.tenant_id = :tenant and source.payer_id = paid.payer_id
                   and source.state not in ('DISCARDED', 'DUPLICATE_SUSPECT')
                   and (source.raw_file_id = paid.raw_file_id
                          and (source.place, earlier.position) < (paid.place, reversal.position)
                        or source.received_at < paid.received_at and source.state <> 'READING')
                 order by (earlier.pccn = reversal.pccn) desc nulls last, source.received_at desc,
                          source.place desc, earlier.position desc
                 limit 1) original on true
              left join lateral (
                select sum(cents) as patient_cents,
                       jsonb_agg(jsonb_build_object(
                         'number', line.line_no, 'ref', line.line_ref,
                         'patientCents', coalesce(cents, 0)) order by line.line_no)
                         filter (where line.line_no is not null) as lines
                  from (select * from remit_line where remit_claim_id = original.id) line
                  full join (
                    select line_no, sum(amount_cents)::bigint as cents from remit_adjustment
                     where remit_claim_id = original.id and group_code = 'PR'
                     group by line_no) part on part.line_no = line.line_no) parts on true
             where reversal.id = any (:reversals)
            """)
        .param("tenant", tenant())
        .param("reversals", reversals.toArray(UUID[]::new))
        .query(
            (row, number) ->
                new Original(
                    row.getObject("id", UUID.class),
                    row.getLong("patient_cents"),
                    List.of(json.readValue(row.getString("lines"), Original.Line[].class))))
        .list();
  }

  @Override
  public void letGo(List<UUID> claims) {
    database
        .sql("update remit_claim set held = false where id = any (:claims)")
        .param("claims", claims.toArray(UUID[]::new))
        .update();
  }

  @Override
  public void note(UUID file, List<Finding> findings) {
    database
        .sql(
            """
            insert into remit_issue
              (tenant_id, practice_id, remittance_id, remit_claim_id, level, line_no, code,
               expected_cents, found_cents)
            select :tenant, owner.practice_id, owner.id, claim, level, line_no, code,
                   expected_cents, found_cents
              from jsonb_to_recordset(cast(:rows as jsonb)) as given
                     (place integer, claim uuid, level text, line_no smallint, code text,
                      expected_cents bigint, found_cents bigint)
              join remittance owner on owner.raw_file_id = :file and owner.place = given.place
            """)
        .param("tenant", tenant())
        .param("file", file)
        .param("rows", json.writeValueAsString(findings.stream().map(JdbcRemitStore::row).toList()))
        .update();
  }

  private static IssueRow row(Finding finding) {
    RemitIssue issue = finding.issue();
    return new IssueRow(
        finding.place(),
        finding.claim(),
        issue.level().name(),
        issue.line(),
        issue.code().name(),
        issue.expected(),
        issue.found());
  }

  @Override
  public List<UUID> ended(UUID file, List<Integer> places) {
    return database
        .sql(
            """
            with ended as (
              select id, concat_ws('|', 'remittance', tenant_id, payer_id, payee_npi, trace_no) as key
                from remittance where raw_file_id = :file and place = any (:places)),
            locked as materialized (
              select pg_advisory_xact_lock(hashtextextended(key, 0))
                from (select distinct key from ended order by key) keys)
            select id from ended where (select count(*) from locked) > 0
            """)
        .param("file", file)
        .param("places", places.toArray(Integer[]::new))
        .query(UUID.class)
        .list();
  }

  @Override
  public List<Ended> summed(List<UUID> remittances) {
    return database
        .sql(
            """
            select one.*, claims.count as claims_found, claims.held as held_found,
                   claims.cents as claims_found_cents, given.count as provider_entries,
                   given.cents as provider_found_cents, twin.id as twin_found
              from remittance one
              cross join lateral (
                select count(*) as count, count(*) filter (where held) as held,
                       coalesce(sum(paid_cents), 0)::bigint as cents
                  from remit_claim where remittance_id = one.id) claims
              cross join lateral (
                select count(*) as count, coalesce(sum(amount_cents), 0)::bigint as cents
                  from remit_provider_adjustment where remittance_id = one.id) given
              left join lateral (
                select other.id from remittance other
                 where other.tenant_id = :tenant and other.trace_no = one.trace_no
                   and other.payee_npi = one.payee_npi and other.payer_id = one.payer_id
                   and other.id <> one.id and other.id <> all (:remittances)
                   and other.state not in ('READING', 'DISCARDED')
                   and (other.state <> 'HELD' or other.id < one.id)
                 order by other.id limit 1) twin on true
             where one.id = any (:remittances)
             order by one.place
            """)
        .param("tenant", tenant())
        .param("remittances", remittances.toArray(UUID[]::new))
        .query(
            (row, number) ->
                new Ended(
                    remittance(row, number),
                    row.getInt("claims_found"),
                    row.getInt("held_found"),
                    row.getLong("claims_found_cents"),
                    row.getLong("provider_found_cents"),
                    row.getInt("provider_entries"),
                    row.getObject("twin_found", UUID.class)))
        .list();
  }

  @Override
  public void decide(State from, List<Decision> decisions, Instant now) {
    int decided =
        database
            .sql(
                """
                update remittance
                   set claims_cents = given.claims_cents, provider_adj_cents = given.provider_cents,
                       claim_count = given.claims, held_count = given.held, state = given.state,
                       reason = given.reason, twin_id = given.twin, state_at = :now
                  from jsonb_to_recordset(cast(:rows as jsonb)) as given
                         (id uuid, claims_cents bigint, provider_cents bigint, claims integer,
                          held integer, state text, reason text, twin uuid)
                 where remittance.id = given.id and remittance.state = :from
                """)
            .param("rows", json.writeValueAsString(decisions.stream().map(this::row).toList()))
            .param("from", from.name())
            .param("now", Timestamp.from(now))
            .update();
    if (decided != decisions.size()) {
      throw new IllegalStateException("a remittance was decided by another worker");
    }
  }

  private DecisionRow row(Decision one) {
    return new DecisionRow(
        one.id(),
        one.claimsCents(),
        one.providerCents(),
        one.claims(),
        one.held(),
        one.state().name(),
        Objects.toString(one.reason(), null),
        one.twin());
  }

  @Override
  public Optional<Remittance> find(UUID id) {
    return one("select * from remittance where id = :id", id);
  }

  @Override
  public Optional<Remittance> lock(UUID id) {
    return one("select * from remittance where id = :id for update", id);
  }

  private Optional<Remittance> one(String sql, UUID id) {
    return database.sql(sql).param("id", id).query(JdbcRemitStore::remittance).optional();
  }

  @Override
  public List<RemittanceClaim> claims(UUID remittance, int after, int most) {
    return claims(remittance, after, most, (id, name, claim) -> claim);
  }

  @Override
  public List<ShownClaim> shown(UUID remittance, int after, int most) {
    return claims(
        remittance,
        after,
        most,
        (id, name, claim) ->
            new ShownClaim(
                claim,
                name == null
                    ? null
                    : cipher.open(names, id, bytes.convertToEntityAttribute(name))));
  }

  private interface Shape<T> {
    T of(UUID id, byte[] name, RemittanceClaim claim);
  }

  private <T> List<T> claims(UUID remittance, int after, int most, Shape<T> shape) {
    return database
        .sql(CLAIMS + " limit :most")
        .param("remittance", remittance)
        .param("after", after)
        .param("most", most)
        .query(
            (row, number) ->
                shape.of(
                    row.getObject("id", UUID.class),
                    row.getBytes("names_enc"),
                    json.readValue(row.getString("content"), RemittanceClaim.class)))
        .list();
  }

  @Override
  public List<Remittance.ProviderAdjustment> providerAdjustments(UUID remittance, int most) {
    return database
        .sql(
            """
            select id, reason, reference, fiscal_period_end, amount_cents
              from remit_provider_adjustment where remittance_id = :remittance order by id limit :most
            """)
        .param("remittance", remittance)
        .param("most", most)
        .query(
            (row, number) ->
                new Remittance.ProviderAdjustment(
                    row.getObject("id", UUID.class),
                    row.getString("reason"),
                    row.getString("reference"),
                    row.getObject("fiscal_period_end", LocalDate.class),
                    row.getLong("amount_cents")))
        .list();
  }

  @Override
  public void released(UUID id, int position, boolean isDone, Instant now) {
    database
        .sql(
            """
            update remittance
               set release_position = :position, state = case when :done then 'RELEASED' else state end,
                   state_at = case when :done then :now else state_at end
             where id = :id
            """)
        .param("position", position)
        .param("done", isDone)
        .param("now", Timestamp.from(now))
        .param("id", id)
        .update();
  }

  @Override
  public long waitingSince(Instant until) {
    return database
        .sql(
            """
            select count(*) from remittance
             where state in ('HELD', 'DUPLICATE_SUSPECT') and state_at < ?
            """)
        .param(Timestamp.from(until))
        .query(Long.class)
        .single();
  }

  @Override
  public List<Remittance> page(Filter filter, UUID last, int most) {
    return database
        .sql(
            """
            select * from remittance
             where (cast(:last as uuid) is null or id < cast(:last as uuid))
               and (cast(:state as text) is null or state = :state)
               and (cast(:payer as uuid) is null or payer_id = cast(:payer as uuid))
               and (cast(:trace as text) is null or trace_no = :trace)
               and (cast(:total as bigint) is null or total_cents = cast(:total as bigint))
             order by id desc limit :most
            """)
        .param("last", Objects.toString(last, null))
        .param("state", Objects.toString(filter.state(), null))
        .param("payer", Objects.toString(filter.payer(), null))
        .param("trace", filter.trace())
        .param("total", Objects.toString(filter.totalCents(), null))
        .param("most", most)
        .query(JdbcRemitStore::remittance)
        .list();
  }

  @Override
  public Remittance.Detail detail(Remittance remittance, int most) {
    return new Remittance.Detail(
        remittance, providerAdjustments(remittance.id(), most), issues(remittance.id(), most));
  }

  private List<RemitIssue> issues(UUID remittance, int most) {
    return database
        .sql(
            """
            select level, line_no, code, expected_cents, found_cents from remit_issue
             where remittance_id = :remittance and remit_claim_id is null order by id limit :most
            """)
        .param("remittance", remittance)
        .param("most", most)
        .query(
            (row, number) ->
                new RemitIssue(
                    RemitIssue.Level.valueOf(row.getString("level")),
                    row.getObject("line_no", Integer.class),
                    RemitIssue.Code.valueOf(row.getString("code")),
                    row.getObject("expected_cents", Long.class),
                    row.getObject("found_cents", Long.class)))
        .list();
  }

  @Override
  public int sameClaims(UUID one, UUID other) {
    return database
        .sql(
            """
            select count(*) from (
              select pcn, status_code, charge_cents, paid_cents from remit_claim
               where remittance_id = :one
              intersect all
              select pcn, status_code, charge_cents, paid_cents from remit_claim
               where remittance_id = :other) same
            """)
        .param("one", one)
        .param("other", other)
        .query(Integer.class)
        .single();
  }

  @Override
  public boolean move(UUID id, State from, State to, Instant now) {
    return database
            .sql(
                """
                update remittance set state = :to, state_at = :now where id = :id and state = :from
                """)
            .param("to", to.name())
            .param("now", Timestamp.from(now))
            .param("id", id)
            .param("from", from.name())
            .update()
        == 1;
  }

  @Override
  public boolean assign(UUID id, UUID practice, UUID payer) {
    int owned =
        database
            .sql(
                """
                update remittance one
                   set practice_id = coalesce(one.practice_id, practice.practice_id),
                       payer_id = coalesce(one.payer_id, payer.payer_id)
                  from partner, practice_ref practice, payer_ref payer
                 where one.id = :id and partner.id = one.partner_id
                   and practice.practice_id = coalesce(one.practice_id, cast(:practice as uuid))
                   and payer.payer_id = coalesce(one.payer_id, cast(:payer as uuid))
                   and payer.payer_id = any (partner.payer_ids)
                """)
            .param("id", id)
            .param("practice", Objects.toString(practice, null))
            .param("payer", Objects.toString(payer, null))
            .update();
    if (owned == 1) {
      database
          .sql(
              """
              with owner as (
                select id, practice_id from remittance where id = :id),
              claims as (
                update remit_claim set practice_id = owner.practice_id from owner
                 where remittance_id = owner.id and remit_claim.practice_id is null),
              lines as (
                update remit_line set practice_id = owner.practice_id from owner, remit_claim claim
                 where claim.remittance_id = owner.id and remit_claim_id = claim.id),
              entries as (
                update remit_adjustment set practice_id = owner.practice_id
                  from owner, remit_claim claim
                 where claim.remittance_id = owner.id and remit_claim_id = claim.id),
              providers as (
                update remit_provider_adjustment set practice_id = owner.practice_id from owner
                 where remittance_id = owner.id)
              update remit_issue set practice_id = owner.practice_id from owner
               where remittance_id = owner.id
              """)
          .param("id", id)
          .update();
    }
    return owned == 1;
  }

  private static Remittance remittance(ResultSet row, int number) throws SQLException {
    String reason = row.getString("reason");
    return new Remittance(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        row.getObject("payer_id", UUID.class),
        row.getObject("raw_file_id", UUID.class),
        row.getInt("place"),
        row.getString("payer_name"),
        row.getString("payer_code"),
        row.getString("payee_name"),
        row.getString("payee_npi"),
        row.getString("trace_no"),
        row.getObject("payment_date", LocalDate.class),
        row.getString("method"),
        row.getLong("total_cents"),
        row.getLong("claims_cents"),
        row.getLong("provider_adj_cents"),
        row.getInt("claim_count"),
        row.getInt("held_count"),
        State.valueOf(row.getString("state")),
        reason == null ? null : RemitIssue.Code.valueOf(reason),
        row.getObject("twin_id", UUID.class),
        row.getInt("release_position"),
        row.getTimestamp("received_at").toInstant(),
        row.getTimestamp("state_at").toInstant());
  }

  private UUID tenant() {
    return TenantContext.require().tenant();
  }
}
