package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.ClaimContent;
import io.claimbuoy.billing.application.ClaimContent.Biller;
import io.claimbuoy.billing.application.ClaimContent.Payment;
import io.claimbuoy.billing.application.ClaimContent.Person;
import io.claimbuoy.billing.application.ClaimContent.Rendering;
import io.claimbuoy.billing.application.ClaimStore.Prepared;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.platform.crypto.SealedColumn;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class JdbcClaimContents {

  private static final String READ =
      """
      select claim.id, practice.id as practice_id, practice.name as practice_name,
             practice.npi as practice_npi, practice.tax_id_enc, practice.address::text as address,
             cover.id as cover_id, cover.order_no, cover.relationship, cover.member_id_enc,
             cover.subscriber_enc, payer.claim_filing_indicator, payer.electronic_id,
             payer.name as payer_name,
             patient.id as patient_id, patient.first_name_enc, patient.last_name_enc,
             patient.birth_date_enc, patient.sex_code, patient.address_enc,
             provider.last_name, provider.first_name, provider.npi, provider.taxonomy,
             visit.place_of_service,
             array(select code from encounter_diagnosis
                    where encounter_id = visit.id order by position) as diagnoses,
             line.all_lines, line.auth_number, claim.charge_cents
        from claim
        join practice on practice.id = claim.practice_id
        join encounter visit on visit.id = claim.encounter_id
        join patient on patient.id = visit.patient_id
        join provider on provider.id = visit.provider_id
        join lateral (
          select known.* from coverage known
           where known.id = claim.coverage_id
              or known.patient_id = visit.patient_id and known.payer_id = claim.payer_id
                 and known.status = 'ACTIVE' and known.effective @> claim.service_date
                 and known.order_no = (select order_no from coverage where id = claim.coverage_id)
           order by known.status = 'ACTIVE' and known.effective @> claim.service_date desc,
                    known.id = claim.coverage_id desc, known.id desc
           limit 1) cover on true
        join payer on payer.id = claim.payer_id
        join lateral (
          select jsonb_agg(
                   jsonb_build_object(
                     'id', own.id, 'serviceDate', visit.service_date, 'code', charge.code,
                     'modifiers', charge.modifiers, 'units', charge.units,
                     'chargeCents', charge.charge_cents, 'pointers', charge.pointers)
                   order by own.line_no)::text as all_lines,
                 (array_agg(granted.auth_number order by own.line_no)
                   filter (where granted.auth_number is not null))[1] as auth_number
            from claim_line own
            join charge_line charge on charge.id = own.charge_line_id
            left join prior_auth_line grant_line on grant_line.id = charge.prior_auth_line_id
            left join prior_auth granted on granted.id = grant_line.prior_auth_id
           where own.claim_id = claim.id) line on true
       where claim.id = any(:claims)
      """;

  private final JdbcClient database;
  private final PersonalData personal;
  private final TaxIdReader taxIds;
  private final JsonMapper json;

  JdbcClaimContents(
      JdbcClient database, PersonalData personal, TaxIdReader taxIds, JsonMapper json) {
    this.database = database;
    this.personal = personal;
    this.taxIds = taxIds;
    this.json = json;
  }

  Map<UUID, Prepared> of(Collection<UUID> claims) {
    Map<UUID, Prepared> found = new HashMap<>();
    Map<UUID, Biller> billers = new HashMap<>();
    database
        .sql(READ)
        .param("claims", claims.toArray(UUID[]::new))
        .query(
            row -> {
              UUID practice = row.getObject("practice_id", UUID.class);
              Biller biller = billers.get(practice);
              if (biller == null) {
                biller = biller(practice, row);
                billers.put(practice, biller);
              }
              found.put(
                  row.getObject("id", UUID.class),
                  new Prepared(row.getObject("cover_id", UUID.class), content(biller, row)));
            });
    return found;
  }

  private Biller biller(UUID practice, ResultSet row) throws SQLException {
    String address = row.getString("address");
    return new Biller(
        row.getString("practice_name"),
        row.getString("practice_npi"),
        taxIds.open(practice, row.getBytes("tax_id_enc")),
        address == null ? null : json.readValue(address, Patient.Address.class));
  }

  private ClaimContent content(Biller biller, ResultSet row) throws SQLException {
    UUID cover = row.getObject("cover_id", UUID.class);
    Coverage.Subscriber holder =
        personal.open(
            PersonalData.SUBSCRIBER,
            cover,
            row.getBytes("subscriber_enc"),
            Coverage.Subscriber.class);
    Person patient = patient(row);
    return new ClaimContent(
        biller,
        new Payment(
            row.getInt("order_no"),
            Coverage.Relationship.valueOf(row.getString("relationship")),
            personal.open(
                PersonalData.MEMBER_ID, cover, row.getBytes("member_id_enc"), String.class),
            row.getString("claim_filing_indicator"),
            row.getString("electronic_id"),
            row.getString("payer_name")),
        holder == null
            ? patient
            : new Person(holder.name(), holder.birthDate(), holder.sex(), null),
        holder == null ? null : patient,
        row.getString("place_of_service"),
        row.getString("auth_number"),
        List.of((String[]) row.getArray("diagnoses").getArray()),
        new Rendering(
            row.getString("last_name"),
            row.getString("first_name"),
            row.getString("npi"),
            row.getString("taxonomy")),
        row.getLong("charge_cents"),
        List.of(json.readValue(row.getString("all_lines"), ClaimContent.Line[].class)));
  }

  private Person patient(ResultSet row) throws SQLException {
    UUID id = row.getObject("patient_id", UUID.class);
    return new Person(
        new Patient.Name(
            opened(PersonalData.FIRST_NAME, id, row, String.class),
            opened(PersonalData.LAST_NAME, id, row, String.class)),
        opened(PersonalData.BIRTH_DATE, id, row, LocalDate.class),
        Patient.Sex.valueOf(row.getString("sex_code")),
        opened(PersonalData.ADDRESS, id, row, Patient.Address.class));
  }

  private <T> T opened(SealedColumn column, UUID id, ResultSet row, Class<T> type)
      throws SQLException {
    return personal.open(column, id, row.getBytes(column.column()), type);
  }
}
