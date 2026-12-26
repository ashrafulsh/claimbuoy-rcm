package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.ClaimAnswers.Status;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.testkit.EventContract;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class ClaimOffice {

  static final String CLAIMS = AuthOffice.ROOT + "claims";
  static final String BATCHES = AuthOffice.ROOT + "claim-batches";

  final ScrubOffice scrub;
  final AuthOffice clinic;
  final Api biller;
  final Api admin;
  private final JdbcClient database;
  private final List<EventReader> answers;

  ClaimOffice(
      JdbcClient database,
      PlatformTransactionManager transactions,
      int port,
      RuleSets rules,
      List<EventReader> readers) {
    this.database = database;
    this.scrub = new ScrubOffice(database, transactions, port, rules);
    this.clinic = scrub.clinic;
    this.biller = new Api(port, clinic.office.with("BILLER").token());
    this.admin = new Api(port, clinic.office.with("TENANT_ADMIN").token());
    this.answers =
        readers.stream()
            .filter(one -> List.of("batch", "claim-status").contains(one.name()))
            .toList();
    write("address", PatientIT.address());
    write("tax-id", Map.of("taxId", "900000001"));
  }

  private void write(String what, Object body) {
    Answer written =
        admin.send("PUT", AuthOffice.ROOT + "practices/" + clinic.practice + "/" + what, body);
    assertThat(written.status()).as("%s", written.body()).isEqualTo(200);
  }

  UUID claim(Object... lines) {
    return of(scrub.finished(lines));
  }

  UUID of(UUID visit) {
    return scrub.ask("select id from claim where encounter_id = '" + visit + "'", UUID.class);
  }

  JsonNode view(UUID claim) {
    Answer shown = biller.get(CLAIMS + "/" + claim);
    assertThat(shown.status()).as("%s", shown.body()).isEqualTo(200);
    return shown.body();
  }

  String state(UUID claim) {
    return scrub.ask("select state from claim where id = '" + claim + "'", String.class);
  }

  Answer send(UUID... claims) {
    return biller.post(BATCHES, Map.of("practiceId", clinic.practice, "claimIds", List.of(claims)));
  }

  Map<String, Object> allReady() {
    return Map.of("practiceId", clinic.practice, "allReady", true);
  }

  UUID queued(UUID... claims) {
    Answer sent = send(claims);
    assertThat(sent.status()).as("%s", sent.body()).isEqualTo(202);
    return UUID.fromString(sent.body().path("batches").path(0).path("id").asString());
  }

  Answer again(UUID claim, String what, Map<String, Object> body) {
    String address = CLAIMS + "/" + claim;
    return biller.send(
        "POST",
        address + "/" + what,
        body,
        "If-Match",
        biller.get(address).tag(),
        "Idempotency-Key",
        UUID.randomUUID().toString());
  }

  UUID decided(String state) {
    UUID claim = claim(ScrubOffice.line("ZZ101", 1));
    tell("BatchSent", queued(claim), Map.of());
    decide(claim, state, "ZZPCN1");
    return claim;
  }

  void decide(UUID claim, String state, String payerNumber) {
    clinic.change(
        "update claim_submission set state = 'ACCEPTED' where claim_id = '%s'".formatted(claim)
            + " and state = 'SUBMITTED'");
    clinic.change(
        "update claim set state = '%s', pccn = %s, version = version + 1 where id = '%s'"
            .formatted(state, payerNumber == null ? null : "'" + payerNumber + "'", claim));
  }

  void listStatuses() {
    clinic.change(
        """
        with added as (
          insert into code_set
            (tenant_id, kind, name, version, effective, source, licence_attested_by,
             licence_attested_at, status)
          select tenant_id, wanted.kind, name, version, effective, source, licence_attested_by,
                 licence_attested_at, status
            from code_set,
                 unnest(array['CLAIM_STATUS_CATEGORY', 'CLAIM_STATUS']) as wanted (kind)
           where code_set.kind = 'PROCEDURE'
          returning id, tenant_id, kind)
        insert into code_entry (tenant_id, code_set_id, code, description, effective, attributes)
        select tenant_id, id, code, description, '[2020-01-01,)',
               case when role <> '' then jsonb_build_object('role', role) end
          from added join (values
            ('CLAIM_STATUS_CATEGORY', 'ZZA2', 'Demo accepted', 'ACCEPTED'),
            ('CLAIM_STATUS_CATEGORY', 'ZZA3', 'Demo rejected', 'REJECTED'),
            ('CLAIM_STATUS_CATEGORY', 'ZZP1', 'Demo pending', 'PENDING'),
            ('CLAIM_STATUS_CATEGORY', 'ZZF1', 'Demo finalized', 'FINALIZED'),
            ('CLAIM_STATUS', 'ZZS01', 'Demo member not found', ''),
            ('CLAIM_STATUS', 'ZZS02', 'Demo waits for review', ''))
            as given (kind, code, description, role) using (kind)
        """);
  }

  static Status status(String category, String status, String entity) {
    return new Status(category, status, entity);
  }

  Event answer(UUID submission, Map<String, Object> more, Status... statuses) {
    UUID claim =
        scrub.ask(
            "select claim_id from claim_submission where id = '" + submission + "'", UUID.class);
    Map<String, Object> said =
        new HashMap<>(
            Map.of(
                "claimId",
                claim,
                "submissionId",
                submission,
                "practiceId",
                clinic.practice,
                "statuses",
                List.of(statuses)));
    said.putAll(more);
    return event("ClaimAcknowledged", claim, said);
  }

  void accepted(UUID submission) {
    tell(answer(submission, Map.of(), status("ZZA2", "ZZS02", "")));
  }

  void acceptedByPayer(UUID submission, String payerNumber) {
    tell(answer(submission, Map.of("payerClaimNumber", payerNumber), status("ZZA2", "ZZS02", "")));
  }

  void rejected(UUID submission) {
    tell(answer(submission, Map.of(), status("ZZA3", "ZZS01", "IL")));
  }

  void tell(String type, UUID batch, Map<String, Object> more) {
    Map<String, Object> said =
        new HashMap<>(Map.of("batchId", batch, "practiceId", clinic.practice));
    said.putAll(more);
    tell(event(type, batch, said));
  }

  UUID sent() {
    UUID claim = claim(ScrubOffice.line("ZZ101", 1));
    tell("BatchSent", queued(claim), Map.of());
    return claim;
  }

  UUID atPayer() {
    UUID claim = sent();
    acceptedByPayer(newest(claim), "ZZPCN1");
    return claim;
  }

  Answer ask(UUID claim) {
    return biller.send("POST", CLAIMS + "/" + claim + "/status-inquiries", "");
  }

  Event reported(UUID inquiry, Map<String, Object> findings) {
    UUID claim =
        scrub.ask("select claim_id from status_inquiry where id = '" + inquiry + "'", UUID.class);
    Map<String, Object> said = new HashMap<>(Map.of("inquiryId", inquiry, "claimId", claim));
    said.putAll(findings);
    return event("ClaimStatusReported", claim, said);
  }

  static Map<String, Object> said(Map<String, Object> more, Status... statuses) {
    Map<String, Object> findings =
        new HashMap<>(Map.of("state", "ANSWERED", "statuses", List.of(statuses)));
    findings.putAll(more);
    return findings;
  }

  private Event event(String type, UUID about, Map<String, Object> said) {
    return new Event(
        UUID.randomUUID(),
        type,
        1,
        Instant.now(),
        clinic.office.tenant,
        clinic.practice,
        about,
        "00-" + "1".repeat(32) + "-" + "2".repeat(16) + "-01",
        JsonMapper.shared().valueToTree(said));
  }

  void tell(Event... events) {
    assertThat(events)
        .allSatisfy(
            event ->
                assertThat(
                        EventContract.faults(
                            "cb.edi.answer.v1", JsonMapper.shared().writeValueAsString(event)))
                    .isEmpty());
    clinic.office.inside(
        () -> {
          answers.forEach(one -> one.apply(List.of(events)));
          return null;
        });
  }

  void omit(UUID batch, String field, String code, UUID... claims) {
    tell(
        "BatchClaimsOmitted",
        batch,
        Map.of(
            "claims",
            Stream.of(claims)
                .map(claim -> Map.of("submissionId", newest(claim), "field", field, "code", code))
                .toList()));
  }

  UUID newest(UUID claim) {
    return scrub.ask(
        "select id from claim_submission where claim_id = '%s' order by seq desc limit 1"
            .formatted(claim),
        UUID.class);
  }

  List<String> submissions(UUID claim) {
    return rows(
        "select concat_ws(' ', seq, frequency, state) from claim_submission where claim_id = '%s'"
                .formatted(claim)
            + " order by seq");
  }

  String batch(UUID batch) {
    JsonNode shown = biller.get(BATCHES + "/" + batch).body();
    return "%s %d %d %d %d"
        .formatted(
            shown.path("state").asString(),
            shown.path("claims").asInt(),
            shown.path("queued").asInt(),
            shown.path("submitted").asInt(),
            shown.path("omitted").asInt());
  }

  List<String> events(UUID claim) {
    return messages("KAFKA", "cb.billing.claim.v1", "claimId", claim).stream()
        .map(
            one ->
                one.path("eventType").asString()
                    + (one.path("payload").has("to")
                        ? " " + one.path("payload").path("to").asString()
                        : ""))
        .toList();
  }

  List<JsonNode> jobs() {
    return messages("RABBIT", "cb.edi.send-batch", "practiceId", clinic.practice);
  }

  private List<JsonNode> messages(String channel, String destination, String key, UUID value) {
    List<JsonNode> sent =
        rows(
                "select payload::text from outbox where channel = '%s' and destination = '%s' order by seq"
                    .formatted(channel, destination))
            .stream()
            .map(JsonMapper.shared()::readTree)
            .filter(one -> one.path("payload").path(key).asString().equals(value.toString()))
            .toList();
    assertThat(sent)
        .allSatisfy(one -> assertThat(EventContract.faults(destination, one.toString())).isEmpty());
    return sent;
  }

  UUID[] copies(int more) {
    clinic.change(
        """
        with own as (
          select claim.id, claim.coverage_id, claim.payer_id, visit.id as visit
            from claim join encounter visit on visit.id = claim.encounter_id
           order by claim.id limit 1),
        visits as (
          insert into encounter
            (tenant_id, practice_id, patient_id, provider_id, coverage_id, service_date,
             place_of_service)
          select tenant_id, practice_id, patient_id, provider_id, encounter.coverage_id,
                 service_date, place_of_service
            from encounter join own on own.visit = encounter.id, generate_series(1, %d)
          returning id, tenant_id, practice_id, service_date),
        lines as (
          insert into charge_line
            (tenant_id, practice_id, encounter_id, line_no, code, units, charge_cents)
          select tenant_id, practice_id, id, 1, 'ZZ101', 1, 15000 from visits
          returning id, encounter_id),
        claims as (
          insert into claim
            (tenant_id, practice_id, encounter_id, coverage_id, payer_id, order_no, service_date,
             state, charge_cents)
          select tenant_id, practice_id, visits.id, own.coverage_id, payer_id, 1, service_date,
                 'READY', 15000
            from visits, own returning id, encounter_id, tenant_id, practice_id),
        runs as (
          insert into scrub_run
            (tenant_id, practice_id, encounter_id, service_date, rule_set_id, set_number,
             subject_hash, content_hash, errors, warnings, micros)
          select visits.tenant_id, visits.practice_id, visits.id, known.service_date, rule_set_id,
                 set_number, subject_hash, content_hash, 0, 0, 0
            from visits, scrub_run known join own on own.visit = known.encounter_id
           where known.is_latest)
        insert into claim_line
          (tenant_id, practice_id, claim_id, charge_line_id, line_no, charge_cents, no_price,
           price_steps)
        select tenant_id, practice_id, claims.id, lines.id, 1, 15000, 'NO_CONTRACT', '[]'
          from claims join lines using (encounter_id)
        """
            .formatted(more));
    return rows("select id from claim where state = 'READY'").stream()
        .map(UUID::fromString)
        .toArray(UUID[]::new);
  }

  List<String> rows(String sql) {
    return clinic.office.inside(() -> database.sql(sql).query(String.class).list());
  }
}
