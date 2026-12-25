package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.Office.Worker;
import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.domain.Tier;
import io.claimbuoy.testkit.RoundTrips;
import io.claimbuoy.testkit.SignedTokens;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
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
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
@Import(RoundTrips.class)
class RoundTripsIT {

  private static final String ROOT = "/api/billing/v1/";
  private static final int AUDIT = 2;

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RoundTrips trips;
  @Autowired private SystemChecks checks;

  private record Filled(Office office, Worker clerk, UUID[] practices, Api admin) {}

  @ParameterizedTest
  @CsvSource({"me, 2", "practices?limit=100, 2", "users?limit=100, 3"})
  void readingManyRowsAsksAsOftenAsReadingOne(String path, int most) {
    assertSameCount(most, filled -> filled.admin().get(ROOT + path));
  }

  @Test
  void personWithManyPracticesIsReadAsOneWithFew() {
    assertSameCount(3, filled -> filled.admin().get(ROOT + "users/" + filled.clerk().id()));
  }

  @Test
  void manyPracticesAreGivenAsOneIs() {
    assertSameCount(
        8 + AUDIT,
        filled ->
            filled
                .admin()
                .send(
                    "PUT",
                    ROOT + "users/" + filled.clerk().id() + "/practices",
                    Map.of("allPractices", false, "practiceIds", List.of(filled.practices())),
                    "If-Match",
                    "\"0\""));
  }

  @Test
  void manyTenantsAreReadAsOneIs() {
    Api platform = new Api(port, SignedTokens.LOCAL.platformAdmin());
    IntStream.range(0, 50).forEach(number -> new Office(database, transactions));

    int one = trips.during(() -> platform.get(ROOT + "tenants?limit=1"));
    int many = trips.during(() -> platform.get(ROOT + "tenants?limit=50"));

    assertThat(many).as("%s", trips.seen()).isEqualTo(one).isLessThanOrEqualTo(2);
  }

  @Test
  void manyAnswersToSystemChecksAreStoredAsOneIs() {
    int one = storing(1);
    int many = storing(50);

    assertThat(many).as("%s", trips.seen()).isEqualTo(one).isLessThanOrEqualTo(3);
  }

  private int storing(int rows) {
    Map<UUID, Set<Tier>> answers =
        database
            .sql(
                """
                insert into system_check (status, started_at)
                select 'RUNNING', now() from generate_series(1, ?) returning id
                """)
            .param(rows)
            .query(UUID.class)
            .list()
            .stream()
            .collect(Collectors.toMap(Function.identity(), id -> Set.of(Tier.KAFKA, Tier.RABBIT)));
    return trips.during(() -> checks.answered(answers));
  }

  private void assertSameCount(int most, Function<Filled, Answer> call) {
    int one = count(1, call);
    int many = count(50, call);

    assertThat(many).as("%s", String.join("\n", trips.seen())).isEqualTo(one).isBetween(1, most);
  }

  private int count(int rows, Function<Filled, Answer> call) {
    Office office = new Office(database, transactions);
    UUID[] practices =
        IntStream.range(0, rows)
            .mapToObj(number -> office.practice("P" + (100 + number)))
            .toArray(UUID[]::new);
    Worker clerk = null;
    for (int number = 0; number < rows; number++) {
      clerk = office.worker(List.of("BILLER", "CODER"), false, practices);
    }
    Filled filled =
        new Filled(office, clerk, practices, new Api(port, office.with("TENANT_ADMIN").token()));
    filled.admin().get(ROOT + "me");
    return trips.during(() -> assertThat(call.apply(filled).status()).isEqualTo(200));
  }
}
