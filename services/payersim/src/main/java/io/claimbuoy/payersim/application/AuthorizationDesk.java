package io.claimbuoy.payersim.application;

import static java.nio.charset.StandardCharsets.US_ASCII;

import io.claimbuoy.payersim.application.AuthorizationStore.Known;
import io.claimbuoy.payersim.application.AuthorizationStore.Route;
import io.claimbuoy.payersim.domain.Asked;
import io.claimbuoy.payersim.domain.AuthorizationQuestion;
import io.claimbuoy.payersim.domain.AuthorizationReply;
import io.claimbuoy.payersim.domain.Ruling;
import io.claimbuoy.payersim.domain.Scenario;
import io.claimbuoy.payersim.domain.SentEnvelope;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.transaction.support.TransactionTemplate;

public class AuthorizationDesk {

  private final Mailbox mailbox;
  private final AuthorizationStore store;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final Duration decideAfter;
  private final Silence silence;

  public AuthorizationDesk(
      Mailbox mailbox,
      AuthorizationStore store,
      TransactionTemplate transaction,
      Clock clock,
      Duration decideAfter,
      Silence silence) {
    this.mailbox = mailbox;
    this.store = store;
    this.transaction = transaction;
    this.clock = clock;
    this.decideAfter = decideAfter;
    this.silence = silence;
  }

  public byte[] askX12(String partner, AuthorizationQuestion question, byte[] body) {
    SentEnvelope sent = question.envelope();
    String text =
        transaction.execute(
            status -> {
              mailbox.open(partner);
              mailbox.take(
                  partner,
                  "278-%09d.txt".formatted(sent.controlNumber()),
                  sent.sender(),
                  sent.controlNumber(),
                  body);
              if (isSilent(question.asked())) {
                return "";
              }
              return AuthorizationReply.to(
                  question,
                  rule(partner, question),
                  mailbox.nextControlNumber(),
                  LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC));
            });
    if (text.isEmpty()) {
      throw silence.keep();
    }
    return text.getBytes(US_ASCII);
  }

  public Optional<byte[]> askFhir(String partner, byte[] body) {
    return FhirAnswer.asked(body).map(asked -> askFhir(partner, asked));
  }

  public byte[] notUnderstood() {
    return FhirAnswer.notUnderstood();
  }

  private byte[] askFhir(String partner, Asked asked) {
    if (isSilent(asked)) {
      throw silence.keep();
    }
    Ruling ruling =
        transaction.execute(
            status -> {
              mailbox.open(partner);
              keep(partner, Route.FHIR, asked);
              return ruling(partner, asked);
            });
    return FhirAnswer.to(asked, ruling, clock.instant());
  }

  private Ruling rule(String partner, AuthorizationQuestion question) {
    Asked asked = question.asked();
    boolean isNew = keep(partner, Route.X12_278, asked);
    Ruling ruling = ruling(partner, asked);
    if (isNew && ruling.state() == Ruling.State.PENDED) {
      Instant due = clock.instant().plus(decideAfter);
      int number = mailbox.nextControlNumber();
      Ruling later = Ruling.on(asked, store.known(partner, asked.trace(), due).number());
      mailbox.answerLater(
          partner,
          new Mailbox.Later(
              "AUTHORIZATION_ANSWER",
              due,
              "278-%09d.txt".formatted(number),
              AuthorizationReply.to(
                      question, later, number, LocalDateTime.ofInstant(due, ZoneOffset.UTC))
                  .getBytes(US_ASCII)));
    }
    return ruling;
  }

  private boolean keep(String partner, Route route, Asked asked) {
    boolean decidesLater = Scenario.of(asked.memberId()) == Scenario.DECIDES_LATER;
    return store.keep(
        partner,
        route,
        asked,
        Ruling.on(asked, "").state(),
        decidesLater ? clock.instant().plus(decideAfter) : null);
  }

  private Ruling ruling(String partner, Asked asked) {
    Known known = store.known(partner, asked.trace(), clock.instant());
    return known.state() == Ruling.State.PENDED ? Ruling.later() : Ruling.on(asked, known.number());
  }

  private static boolean isSilent(Asked asked) {
    return Scenario.of(asked.memberId()) == Scenario.NO_ANSWER_IN_TIME;
  }
}
