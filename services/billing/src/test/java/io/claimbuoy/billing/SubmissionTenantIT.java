package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.testkit.RoundTrips;
import io.claimbuoy.testkit.SignedTokens;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
@Import(RoundTrips.class)
class SubmissionTenantIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private List<EventReader> readers;
  @Autowired private RoundTrips trips;

  private ClaimOffice office;

  @BeforeEach
  void openAnOffice() {
    office = new ClaimOffice(database, transactions, port, rules, readers);
  }

  @Test
  void aBatchOfAnotherCompanyIsNotFound() {
    UUID batch = office.queued(office.claim(line("ZZ101", 1)));
    ClaimOffice other = new ClaimOffice(database, transactions, port, rules, readers);

    assertThat(contents(other.clinic.office.tenant, batch, null).status()).isEqualTo(404);
    assertThat(contents(office.clinic.office.tenant, UUID.randomUUID(), null).status())
        .isEqualTo(404);
    assertThat(contents(office.clinic.office.tenant, batch, null).status()).isEqualTo(200);
  }

  @Test
  void onlyTheExchangeReadsTheContents() {
    UUID batch = office.queued(office.claim(line("ZZ101", 1)));

    for (String token :
        List.of(
            SignedTokens.LOCAL.service("ledger"),
            office.clinic.office.with("TENANT_ADMIN").token())) {
      assertThat(contents(token, office.clinic.office.tenant, batch, null).status()).isIn(401, 403);
    }
  }

  @Test
  void theContentsSayWhatWasQueued() {
    UUID claim = office.claim(line("ZZ101", 1));
    UUID batch = office.queued(claim);
    office.clinic.change("update provider set taxonomy = 'ZZTAX00002'");

    JsonNode body = contents(office.clinic.office.tenant, batch, null).body();

    assertThat(body.path("practiceId").asString()).isEqualTo(office.clinic.practice.toString());
    assertThat(body.has("next") && !body.path("next").isNull()).isFalse();
    assertThat(body.path("items").size()).isEqualTo(1);
    JsonNode one = body.path("items").path(0);
    assertThat(one.path("claimId").asString()).isEqualTo(claim.toString());
    assertThat(one.path("pcn").asString()).matches("[0-9A-Z]{17}");
    assertThat(one.path("frequency").asString()).isEqualTo("1");
    assertThat(one.path("biller").path("taxId").asString()).isEqualTo("900000001");
    assertThat(one.path("coverage").path("memberId").asString()).isEqualTo(office.clinic.member);
    assertThat(one.path("subscriber").path("lastName").asString()).isEqualTo("Testerson");
    assertThat(one.path("rendering").path("npi").asString()).isNotBlank();
    assertThat(one.path("rendering").path("taxonomy").asString()).isNotEqualTo("ZZTAX00002");
    assertThat(one.path("lines").path(0).path("code").asString()).isEqualTo("ZZ101");
    assertThat(one.path("totalCents").asLong())
        .isEqualTo(one.path("lines").path(0).path("chargeCents").asLong())
        .isGreaterThan(1);
  }

  @Test
  void whatLeftIsNotGivenAgain() {
    UUID batch = office.queued(office.claim(line("ZZ101", 1)));
    office.tell("BatchSent", batch, Map.of());

    assertThat(contents(office.clinic.office.tenant, batch, null).body().path("items").size())
        .isZero();
  }

  @Test
  void aLongBatchIsReadInPartsWithTheSameStatements() {
    office.claim(line("ZZ101", 1));
    UUID tenant = office.clinic.office.tenant;
    UUID small = office.queued(office.copies(1)[0]);
    UUID large = office.queued(office.copies(201));
    int one = trips.during(() -> contents(tenant, small, null));

    Set<String> seen = new HashSet<>();
    JsonNode[] first = new JsonNode[1];
    int many = trips.during(() -> first[0] = contents(tenant, large, null).body());
    first[0].path("items").forEach(each -> seen.add(each.path("submissionId").asString()));
    assertThat(seen).hasSize(200);
    JsonNode rest =
        contents(tenant, large, UUID.fromString(first[0].path("next").asString())).body();
    rest.path("items").forEach(each -> seen.add(each.path("submissionId").asString()));

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one);
    assertThat(seen).hasSize(queued(large)).hasSizeGreaterThan(200);
    assertThat(rest.has("next") && !rest.path("next").isNull()).isFalse();
  }

  private int queued(UUID batch) {
    return office.scrub.ask(
        "select count(*)::integer from claim_submission where batch_id = '" + batch + "'",
        Integer.class);
  }

  private Answer contents(UUID tenant, UUID batch, UUID after) {
    return contents(SignedTokens.LOCAL.service("edi"), tenant, batch, after);
  }

  private Answer contents(String token, UUID tenant, UUID batch, UUID after) {
    return new Api(port, token)
        .send(
            "POST",
            "/internal/v1/submissions/content",
            after == null ? Map.of("batchId", batch) : Map.of("batchId", batch, "after", after),
            "X-CB-Tenant",
            tenant.toString());
  }
}
