package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Polls;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest
@ContextConfiguration(initializers = EdiServices.class)
@Import({Desk.class, RemitLine.class})
class PollTenantIT {

  private static final Duration LIMIT = Duration.ofSeconds(30);

  @Autowired private Desk desk;
  @Autowired private RemitLine remittances;
  @Autowired private TenantWalk tenants;
  @Autowired private Polls polls;
  @Autowired private JdbcClient database;
  @Autowired private MeterRegistry metrics;

  @Test
  void eachFileBelongsToTheTenantOfItsPartner() {
    Office one = desk.open();
    Office other = desk.open();
    one.mailbox().offer("a", Desk.answer(7, "0001"));
    other.mailbox().offer("a", Desk.answer(7, "0001"));

    round();

    for (Office office : List.of(one, other)) {
      Awaitility.await()
          .atMost(LIMIT)
          .until(() -> desk.states(office).equals(List.of("PROCESSED")));
      assertThat(desk.files(office))
          .extracting(row -> row.get("tenant_id"), row -> row.get("partner_id"))
          .containsExactly(tuple(office.tenant(), office.partner()));
    }
  }

  @Test
  void aPartnerIsAskedOnceInItsPaceAndNotWhilePaused() {
    Office paused = desk.open();
    desk.read(paused, () -> database.sql("update partner set status = 'INACTIVE'").update());
    Office active = desk.open();

    round();
    round();

    Awaitility.await().atMost(LIMIT).until(() -> !active.mailbox().calls.isEmpty());
    Office last = desk.open();
    round();
    Awaitility.await().atMost(LIMIT).until(() -> !last.mailbox().calls.isEmpty());
    assertThat(active.mailbox().calls).containsExactly("GET out");
    assertThat(paused.mailbox().calls).isEmpty();
  }

  @Test
  void theOldestContactIsMeasured() {
    Office office = desk.open();
    desk.read(
        office,
        () ->
            database
                .sql(
                    """
                    update partner set last_contact_at = now() - interval '2 hours',
                           next_poll_at = now() + interval '1 hour'
                    """)
                .update());

    round();

    assertThat(metrics.get("cb.edi.poll.age.seconds").gauge().value()).isGreaterThan(7000);
  }

  @Test
  void aRemittanceThatIsHeldForADayIsMeasured() {
    RemitLine.Clinic clinic = remittances.open();
    double before = held();
    remittances.read(clinic, RemitFile.of(7, "81", RemitFile.SIMPLE));

    round();
    assertThat(held()).isEqualTo(before);
    desk.read(
        clinic.office(),
        () ->
            database.sql("update remittance set state_at = now() - interval '25 hours'").update());
    round();

    assertThat(held()).isEqualTo(before + 1);
  }

  private double held() {
    return metrics.get("cb.remit.held.open").gauge().value();
  }

  private void round() {
    tenants.each("partner-poll", polls::begin).run();
  }
}
