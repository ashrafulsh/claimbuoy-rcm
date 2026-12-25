package io.claimbuoy.billing.adapter.out.edi;

import io.claimbuoy.billing.application.PayerDesk;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.EligibilityCheck;
import io.claimbuoy.billing.domain.EligibilityCheck.Findings;
import io.claimbuoy.billing.domain.EligibilityCheck.Source;
import io.claimbuoy.billing.domain.Patient;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.ServiceToken;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
class ExchangeDesk implements PayerDesk {

  private record Person(String firstName, String lastName, LocalDate birthDate, Patient.Sex sex) {

    static Person of(Coverage.Subscriber person) {
      return person == null
          ? null
          : new Person(
              person.name().first(), person.name().last(), person.birthDate(), person.sex());
    }
  }

  private record Wish(
      UUID checkId,
      UUID practiceId,
      String trace,
      UUID payerId,
      String payerName,
      String payerCode,
      String providerName,
      String npi,
      String memberId,
      Person subscriber,
      Person patient,
      String serviceType,
      LocalDate onDate) {}

  private record Job(UUID checkId, String trace) {}

  private static final Logger LOG = LoggerFactory.getLogger(ExchangeDesk.class);
  private static final Duration CONNECT = Duration.ofSeconds(1);
  private static final int A_PERSON_WAITS = 5;
  private static final int NOBODY_WAITS = 1;

  private final RestClient waiting;
  private final RestClient quick;
  private final Outbox outbox;
  private final MeterRegistry metrics;

  ExchangeDesk(
      RestClient.Builder clients,
      @Value("${claimbuoy.exchange}") String address,
      @Value("${claimbuoy.accounts.address}") String accounts,
      @Value("${claimbuoy.accounts.secret}") String secret,
      @Value("${claimbuoy.live-patience:PT22S}") Duration patience,
      Outbox outbox,
      MeterRegistry metrics,
      Clock clock) {
    ServiceToken token =
        new ServiceToken(
            clients, accounts + "/realms/claimbuoy", "claimbuoy-billing", secret, clock);
    this.quick =
        clients
            .clone()
            .baseUrl(address + "/internal/v1/eligibility")
            .requestInterceptor(
                (request, body, next) -> {
                  request.getHeaders().setBearerAuth(token.get());
                  request
                      .getHeaders()
                      .set("X-CB-Tenant", TenantContext.require().tenant().toString());
                  return next.execute(request, body);
                })
            .build();
    JdkClientHttpRequestFactory patient =
        new JdkClientHttpRequestFactory(
            HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
    patient.setReadTimeout(patience);
    this.waiting = quick.mutate().requestFactory(patient).build();
    this.outbox = outbox;
    this.metrics = metrics;
  }

  @Override
  public Findings ask(Question question) {
    Timer.Sample begun = Timer.start();
    String result = "SILENT";
    try {
      Findings said = waiting.post().body(wish(question)).retrieve().requiredBody(Findings.class);
      result = said.state().name();
      return said;
    } catch (RestClientException silent) {
      LOG.atInfo()
          .addKeyValue("check", question.check().id())
          .addKeyValue("failure", silent.getClass().getSimpleName())
          .log("a payer did not answer in time");
      throw new Silent(silent);
    } finally {
      begun.stop(metrics.timer("cb.eligibility", "result", result));
    }
  }

  @Override
  public Words words(UUID check) {
    try {
      return quick.get().uri("/{id}/words", check).retrieve().requiredBody(Words.class);
    } catch (RestClientException away) {
      throw new Silent(away);
    }
  }

  @Override
  public void askLater(List<EligibilityCheck> checks) {
    outbox.enqueue(
        checks.stream()
            .map(
                check ->
                    new Message(
                            "cb.edi.inquiry",
                            "CheckEligibility",
                            check.id(),
                            check.practiceId(),
                            new Job(check.id(), check.trace()))
                        .withPriority(
                            check.source() == Source.PERSON ? A_PERSON_WAITS : NOBODY_WAITS))
            .toList());
  }

  private static Wish wish(Question question) {
    EligibilityCheck check = question.check();
    return new Wish(
        check.id(),
        check.practiceId(),
        check.trace(),
        question.payer().id(),
        question.payer().name(),
        question.payer().electronicId(),
        question.practice().name(),
        question.practice().npi(),
        question.coverage().terms().memberId(),
        Person.of(question.subscriber()),
        Person.of(question.dependent()),
        check.serviceType(),
        check.onDate());
  }
}
