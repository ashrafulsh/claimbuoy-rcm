package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class ProvidersIT {

  private static final String PROVIDERS = "/api/billing/v1/providers";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;
  private UUID practice;
  private Api api;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    practice = office.practice("QFP");
    api = new Api(port, office.with("BILLING_MANAGER").token());
  }

  @Test
  void theCheckDigitDecides() {
    Answer right = api.post(PROVIDERS, provider(practice, "9000000023"));
    Answer wrong = api.post(PROVIDERS, provider(practice, "9000000014"));

    assertThat(right.status()).isEqualTo(201);
    assertThat(wrong.status()).isEqualTo(422);
    assertThat(wrong.body().path("errors").findValuesAsString("detail"))
        .containsExactly("The check digit is wrong.");
  }

  @Test
  void inventedNumbersAreRefusedOutsideADemoTenant() {
    office.inside(
        () ->
            database
                .sql("update tenant_registry set demo = false where id = ?")
                .param(office.tenant)
                .update());

    assertThat(api.post(PROVIDERS, provider(practice, "9000000023")).status()).isEqualTo(422);
    assertThat(api.post(PROVIDERS, provider(practice, "1234567893")).status()).isEqualTo(201);
  }

  @Test
  void aPersonSeesOnlyProvidersOfTheirPractices() {
    UUID other = office.practice("OTH");
    api.post(PROVIDERS, provider(practice, "9000000023"));
    UUID hidden = api.post(PROVIDERS, provider(other, "9000000031")).id();
    Api limited = api.as(office.worker(List.of("BILLING_MANAGER"), false, practice).token());

    assertThat(limited.get(PROVIDERS).body().path("items").findValuesAsString("npi"))
        .containsExactly("9000000023");
    assertThat(limited.get(PROVIDERS + "/" + hidden).status()).isEqualTo(404);
    assertThat(limited.post(PROVIDERS, provider(other, "9000000049")).status()).isEqualTo(422);
  }

  @Test
  void aPracticeANameOrAnNpiNarrowsTheList() {
    UUID other = office.practice("OTH");
    api.post(PROVIDERS, provider(practice, "9000000023"));
    api.post(PROVIDERS, provider(other, "9000000031"));

    assertThat(npis("?practiceId=" + other)).containsExactly("9000000031");
    assertThat(npis("?q=900000002")).containsExactly("9000000023");
    assertThat(npis("?q=nobody")).isEmpty();
    assertThat(api.get(PROVIDERS + "?q=").status()).isEqualTo(422);
  }

  private List<String> npis(String query) {
    return api.get(PROVIDERS + query).body().path("items").findValuesAsString("npi");
  }

  @Test
  void pagesFollowEachOther() {
    UUID other = office.practice("OTH");
    api.post(PROVIDERS, provider(practice, "9000000023"));
    api.post(PROVIDERS, provider(other, "9000000023"));
    api.post(PROVIDERS, provider(practice, "9000000031"));

    Answer first = api.get(PROVIDERS + "?limit=2");
    Answer second = api.get(PROVIDERS + "?limit=2&cursor=" + first.body().path("next").asString());

    assertThat(first.body().path("items").findValuesAsString("npi"))
        .containsExactly("9000000023", "9000000023");
    assertThat(second.body().path("items").findValuesAsString("npi")).containsExactly("9000000031");
  }

  @Test
  void theTaxIdIsStoredSealedAndShownWithItsLastDigits() {
    String address = "/api/billing/v1/practices/" + practice + "/tax-id";
    Api admin = api.as(office.with("TENANT_ADMIN").token());

    Answer set = admin.send("PUT", address, Map.of("taxId", "000001234"));

    assertThat(set.body().path("masked").asString()).isEqualTo("*****1234");
    assertThat(api.get(address).body().path("masked").asString()).isEqualTo("*****1234");
    assertThat(api.get(address + "/full").status()).isEqualTo(403);
    assertThat(admin.get(address + "/full").body().path("taxId").asString()).isEqualTo("000001234");
    assertThat(admin.send("PUT", address, Map.of("taxId", "00-001234")).status()).isEqualTo(422);
    byte[] stored =
        office.inside(
            () ->
                database
                    .sql("select tax_id_enc from practice where id = ?")
                    .param(practice)
                    .query((row, number) -> row.getBytes(1))
                    .single());
    assertThat(new String(stored, java.nio.charset.StandardCharsets.ISO_8859_1))
        .doesNotContain("000001234");
    assertThat(trail()).containsExactly("TAX_ID_CHANGED", "ACCESS_DENIED", "TAX_ID_READ");
  }

  private List<String> trail() {
    return office.inside(
        () ->
            database
                .sql(
                    """
                    select action from audit_log
                     where action like 'TAX%' or action = 'ACCESS_DENIED' order by seq
                    """)
                .query(String.class)
                .list());
  }

  static Map<String, Object> provider(UUID practice, String npi) {
    return Map.of("practiceId", practice, "npi", npi, "firstName", "Ada", "lastName", "Demo");
  }
}
