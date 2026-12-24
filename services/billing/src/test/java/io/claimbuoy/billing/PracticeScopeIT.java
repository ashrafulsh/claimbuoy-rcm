package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Office.Worker;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ContextConfiguration(initializers = BillingServices.class)
class PracticeScopeIT {

  @Autowired private RestTestClient client;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;
  private UUID family;
  private UUID bones;
  private UUID children;

  @BeforeEach
  void openAnOfficeWithThreeClients() {
    office = new Office(database, transactions);
    family = office.practice("QFP");
    bones = office.practice("MGO");
    children = office.practice("LFP");
  }

  @Test
  void userSeesOnlyAssignedPractice() {
    Worker biller = office.worker(List.of("BILLER"), false, family, bones);

    assertThat(practicesOf(biller)).containsExactly("MGO", "QFP");
  }

  @Test
  void userWithoutAPracticeSeesNone() {
    assertThat(practicesOf(office.worker(List.of("BILLER"), false))).isEmpty();
  }

  @Test
  void userWithAllPracticesSeesThemAll() {
    assertThat(practicesOf(office.worker(List.of("BILLER"), true)))
        .containsExactly("LFP", "MGO", "QFP");
  }

  @Test
  void administratorSeesThemAllWithoutAnyAssignment() {
    assertThat(practicesOf(office.worker(List.of("TENANT_ADMIN"), false)))
        .containsExactly("LFP", "MGO", "QFP");
  }

  @Test
  void practiceOutsideTheScopeLooksLikeAMissingOne() {
    Worker manager = office.worker(List.of("BILLING_MANAGER"), false, family);

    assertThat(statusOf(manager, family)).isEqualTo(200);
    assertThat(statusOf(manager, children)).isEqualTo(404);
    assertThat(statusOf(manager, UUID.randomUUID())).isEqualTo(404);
  }

  @Test
  void practiceOfAnotherTenantLooksLikeAMissingOne() {
    Office other = new Office(database, transactions);

    assertThat(statusOf(other.with("TENANT_ADMIN"), family)).isEqualTo(404);
    assertThat(practicesOf(other.with("TENANT_ADMIN"))).isEmpty();
  }

  private int statusOf(Worker worker, UUID practice) {
    return client
        .get()
        .uri("/api/billing/v1/practices/{id}", practice)
        .header("Authorization", "Bearer " + worker.token())
        .exchange()
        .returnResult(String.class)
        .getStatus()
        .value();
  }

  private List<String> practicesOf(Worker worker) {
    record Named(String code) {}
    record Me(List<Named> practices) {}
    return client
        .get()
        .uri("/api/billing/v1/me")
        .header("Authorization", "Bearer " + worker.token())
        .exchange()
        .expectStatus()
        .isOk()
        .expectBody(Me.class)
        .returnResult()
        .getResponseBody()
        .practices()
        .stream()
        .map(Named::code)
        .toList();
  }
}
