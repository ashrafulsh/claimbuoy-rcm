package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Outbound;
import io.claimbuoy.testkit.RoundTrips;
import io.claimbuoy.testkit.SignedTokens;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, RoundTrips.class})
class RoundTripsIT {

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  @LocalServerPort private int port;
  @Autowired private Desk desk;
  @Autowired private JdbcClient database;
  @Autowired private RoundTrips trips;
  @Autowired private Outbound outbound;

  @ParameterizedTest
  @CsvSource({
    "files?limit=100, 2",
    "partners?limit=100, 2",
    "outbound-batches?limit=100, 2",
    "files/FILE, 5",
    "remittances?limit=100, 2",
    "remittances/PAYMENT, 5",
    "remittances/PAYMENT/claims?limit=100, 8"
  })
  void readingManyRowsAsksAsOftenAsReadingOne(String path, int most) throws Exception {
    int one = reading(path, 1);
    int many = reading(path, 50);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one).isBetween(1, most);
  }

  @Test
  void aFileWithManySetsIsStoredAsOneWithFew() {
    int one = storing(1);
    int many = storing(50);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one);
  }

  @Test
  void aBatchWithManyClaimsIsSentAsOneWithFew() {
    sending(1);
    int one = sending(1);
    int many = sending(50);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one);
  }

  private int sending(int claims) {
    UUID payer = UUID.randomUUID();
    Office office = desk.openFor(payer);
    SentClaims batch = SentClaims.of(UUID.randomUUID(), claims);
    int count =
        trips.during(
            () ->
                Desk.inside(
                    office.tenant(),
                    () -> {
                      outbound.send(batch.batch(), batch.practice(), payer);
                      return null;
                    }));
    assertThat(desk.states(office)).containsExactly("SENT");
    assertThat(desk.count(office, "outbound_claim")).isEqualTo(claims);
    return count;
  }

  private int reading(String path, int rows) throws Exception {
    Office office = desk.open();
    UUID file =
        desk.read(
            office,
            () ->
                database
                    .sql(
                        """
                        with others as (
                          insert into partner
                            (tenant_id, name, sender_id, receiver_id, base_url, secret_enc,
                             poll_seconds)
                          select :tenant, 'Demo ' || n, 'CLAIMBUOY', 'PAYERSIM', 'http://nowhere',
                                 '\\x00', 60 from generate_series(2, :rows) n),
                        files as (
                          insert into raw_file
                            (tenant_id, partner_id, direction, partner_file_name, sha256,
                             size_bytes, state)
                          select :tenant, :partner, 'IN', 'a.txt', sha256(convert_to(n::text, 'UTF8')),
                                 0, 'PROCESSED' from generate_series(1, :rows) n
                          returning id),
                        first as (select id from files limit 1),
                        envelopes as (
                          insert into interchange
                            (tenant_id, partner_id, raw_file_id, direction, sender_id, receiver_id,
                             control_no, interchange_date, accepted)
                          select :tenant, :partner, id, 'IN', 'PAYERSIM', 'CLAIMBUOY', n, '2026-12-25', true
                            from first, generate_series(1, :rows) n
                          returning id),
                        batches as (
                          insert into outbound_batch
                            (id, tenant_id, practice_id, payer_id, state, state_at)
                          select gen_random_uuid(), :tenant, :partner, :partner, 'HELD', now()
                            from generate_series(1, :rows)),
                        sets as (
                          insert into transaction_set
                            (tenant_id, interchange_id, group_control, set_control, type, state)
                          select :tenant, id, 1, '0001', '999', 'ACCEPTED' from envelopes
                          returning id),
                        payments as (
                          insert into remittance
                            (id, tenant_id, raw_file_id, transaction_set_id, place, partner_id,
                             payer_name, payer_code, payee_name, payee_npi, trace_no, payment_date,
                             method, total_cents, received_at, state_at)
                          select case n when 1 then first.id else uuidv7() end, :tenant, first.id,
                                 (select id from sets limit 1), n, :partner, 'Demo', '', 'Demo', '',
                                 'ZZ' || n, '2026-12-25', 'ACH', 0, now(), now()
                            from first, generate_series(1, :rows) n
                          returning id, place),
                        paid as (
                          insert into remit_claim
                            (id, tenant_id, remittance_id, position, pcn, status_code, charge_cents,
                             paid_cents, patient_resp_cents, held)
                          select uuidv7(), :tenant, id, n, 'ZZ' || n, '1', 0, 0, 0, false
                            from payments, generate_series(1, :rows) n where place = 1
                          returning id),
                        paid_lines as (
                          insert into remit_line
                            (remit_claim_id, line_no, tenant_id, code, modifiers, charge_cents,
                             paid_cents, remarks)
                          select id, 1, :tenant, 'ZZ101', '{}', 0, 0, '{}' from paid)
                        select id from first
                        """)
                    .param("tenant", office.tenant())
                    .param("partner", office.partner())
                    .param("rows", rows)
                    .query(UUID.class)
                    .single());
    String token =
        SignedTokens.LOCAL.person(office.tenant(), UUID.randomUUID(), "TENANT_ADMIN", "BILLER");
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://127.0.0.1:"
                        + port
                        + "/api/edi/v1/"
                        + path.replace("FILE", file.toString())
                            .replace("PAYMENT", file.toString())))
            .header("Authorization", "Bearer " + token)
            .build();
    HTTP.send(request, BodyHandlers.ofString());
    return trips.during(
        () -> assertThat(HTTP.send(request, BodyHandlers.ofString()).statusCode()).isEqualTo(200));
  }

  private int storing(int sets) {
    Office office = desk.open();
    StringBuilder text = new StringBuilder();
    for (int set = 1; set <= sets; set++) {
      text.append(
          """
          ST*999*%04d*005010X231A1~
          AK1*HC*%d*005010X222A1~
          AK2*837*0001*005010X222A1~
          IK5*A~
          AK9*A*1*1*1~
          SE*6*%04d~
          """
              .formatted(set, set, set));
    }
    byte[] file = Desk.envelope(7, false, "FA", "005010X231A1", text.toString(), sets);
    UUID id = desk.received(office, file);
    int count = trips.during(() -> desk.process(office, id));
    assertThat(desk.count(office, "transaction_set")).isEqualTo(sets);
    assertThat(desk.count(office, "ack_result")).isEqualTo(sets);
    return count;
  }
}
