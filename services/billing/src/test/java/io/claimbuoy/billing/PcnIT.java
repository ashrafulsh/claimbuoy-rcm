package io.claimbuoy.billing;

import static io.claimbuoy.billing.ScrubOffice.line;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.platform.messaging.EventReader;
import java.security.SecureRandom;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class PcnIT {

  private static final class Fixed extends SecureRandom {
    private static final long serialVersionUID = 1L;
    private static final int SIGNS = 17;
    private final AtomicInteger asked = new AtomicInteger();

    @Override
    public int nextInt(int bound) {
      return Math.max(0, asked.getAndIncrement() / SIGNS - 1);
    }
  }

  @TestBean private SecureRandom claimNumbers;
  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private RuleSets rules;
  @Autowired private List<EventReader> readers;

  static SecureRandom claimNumbers() {
    return new Fixed();
  }

  @Test
  void collisionTakesAnother() {
    ClaimOffice office = new ClaimOffice(database, transactions, port, rules, readers);
    UUID first = office.claim(line("ZZ101", 1));
    UUID second = office.claim(line("ZZ102", 1));

    office.queued(first);
    office.queued(second);

    assertThat(office.rows("select pcn from claim_submission order by created_at"))
        .containsExactly("0".repeat(17), "1".repeat(17));
  }
}
