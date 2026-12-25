package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.stream.IntStream;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = InquiryCrowdIT.PatientServices.class)
@Import(Desk.class)
class InquiryCrowdIT {

  static final class PatientServices
      implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
      new EdiServices().initialize(context);
      TestPropertyValues.of("claimbuoy.live-patience=PT20S").applyTo(context);
    }
  }

  @LocalServerPort private int port;
  @Autowired private Desk desk;

  @Test
  void aCrowdOfQuestionsReachesThePartnerTwentyAtATime() {
    UUID payer = UUID.randomUUID();
    Office office = desk.openFor(payer);
    InquiryLine line = new InquiryLine(port, payer);
    office.mailbox().heldReply = new CountDownLatch(1);

    List<CompletableFuture<Integer>> asked =
        IntStream.range(0, 30)
            .mapToObj(
                number ->
                    CompletableFuture.supplyAsync(
                        () -> line.ask(office.tenant(), line.wish(UUID.randomUUID())).statusCode(),
                        task -> Thread.ofVirtual().start(task)))
            .toList();
    Awaitility.await()
        .atMost(Duration.ofSeconds(15))
        .until(() -> asked.stream().filter(CompletableFuture::isDone).count() >= 10);

    assertThat(office.mailbox().calls).hasSizeLessThanOrEqualTo(20);
    office.mailbox().heldReply.countDown();
    List<Integer> answers = asked.stream().map(CompletableFuture::join).toList();
    assertThat(office.mailbox().calls).hasSize(20);
    assertThat(answers).filteredOn(status -> status == 503).hasSize(10);
    assertThat(answers).filteredOn(status -> status == 200).hasSize(20);
  }
}
