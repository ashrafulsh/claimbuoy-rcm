package io.claimbuoy.payersim.application;

import static java.nio.charset.StandardCharsets.US_ASCII;

import io.claimbuoy.payersim.domain.Answers;
import io.claimbuoy.payersim.domain.SentEnvelope;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.springframework.transaction.support.TransactionTemplate;

public class Stage {

  public enum Sample {
    SYNTAX_ANSWER,
    ASKS_FOR_ANSWER,
    REUSED_NUMBER,
    BROKEN
  }

  public static final String PRODUCT = "CLAIMBUOY";
  public static final String SIMULATOR = "PAYERSIM";

  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuMMdd", Locale.ROOT);
  private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HHmm", Locale.ROOT);
  private static final int ANSWER_REQUESTED = 100;

  private final Mailbox mailbox;
  private final AuthorizationStore authorizations;
  private final ClaimStore claims;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public Stage(
      Mailbox mailbox,
      AuthorizationStore authorizations,
      ClaimStore claims,
      TransactionTemplate transaction,
      Clock clock) {
    this.mailbox = mailbox;
    this.authorizations = authorizations;
    this.claims = claims;
    this.transaction = transaction;
    this.clock = clock;
  }

  public Mailbox.Overview open(String partner) {
    return transaction.execute(
        status -> {
          mailbox.open(partner);
          return mailbox.overview(partner);
        });
  }

  public void rejectEnvelopes(String partner, boolean rejects) {
    transaction.executeWithoutResult(
        status -> {
          mailbox.open(partner);
          mailbox.rejectEnvelopes(partner, rejects);
        });
  }

  public void send(String partner, Sample sample) {
    transaction.executeWithoutResult(
        status -> {
          mailbox.open(partner);
          int number = mailbox.nextControlNumber();
          String text = answerTo("0001", number);
          switch (sample) {
            case SYNTAX_ANSWER -> offer(partner, number, text);
            case ASKS_FOR_ANSWER ->
                offer(
                    partner,
                    number,
                    text.substring(0, ANSWER_REQUESTED)
                        + "1"
                        + text.substring(ANSWER_REQUESTED + 1));
            case REUSED_NUMBER -> {
              offer(partner, number, text);
              offer(partner, number, answerTo("0002", number));
            }
            case BROKEN -> offer(partner, number, text.substring(0, text.length() / 2));
          }
        });
  }

  public void sendLastAgain(String partner) {
    if (!mailbox.offerLastAgain(partner)) {
      throw new Refusal(409, "nothing-sent", "Nothing was sent to this mailbox yet.");
    }
  }

  public void sendLastRenumbered(String partner) {
    transaction.executeWithoutResult(
        status -> {
          Mailbox.Sent last =
              mailbox
                  .lastSent(partner)
                  .orElseThrow(
                      () ->
                          new Refusal(
                              409, "nothing-sent", "Nothing was sent to this mailbox yet."));
          mailbox.offer(
              partner, last.name(), Answers.renumbered(last.body(), mailbox.nextControlNumber()));
        });
  }

  public int advance(String partner) {
    return transaction.execute(
        status -> mailbox.deliverNow(partner) + authorizations.decideNow(partner, clock.instant()));
  }

  public List<AuthorizationStore.Known> authorizations(String partner) {
    return authorizations.last(partner, clock.instant());
  }

  public List<ClaimStore.Known> claims(String partner) {
    return claims.last(partner);
  }

  public void deliverDue() {
    mailbox.deliverDue(clock.instant());
  }

  private void offer(String partner, int number, String text) {
    mailbox.offer(partner, "999-%09d.txt".formatted(number), text.getBytes(US_ASCII));
  }

  private String answerTo(String set, int number) {
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    SentEnvelope invented =
        new SentEnvelope(
            PRODUCT,
            SIMULATOR,
            DATE.format(now),
            TIME.format(now),
            1,
            false,
            List.of(new SentEnvelope.Group("HC", 1, List.of(new SentEnvelope.Set("837", set)))));
    return Answers.accepted(invented, number, now);
  }
}
