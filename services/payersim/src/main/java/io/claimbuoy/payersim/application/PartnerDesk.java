package io.claimbuoy.payersim.application;

import static java.nio.charset.StandardCharsets.US_ASCII;

import io.claimbuoy.payersim.application.Mailbox.Later;
import io.claimbuoy.payersim.application.Mailbox.Offered;
import io.claimbuoy.payersim.application.Mailbox.Taken;
import io.claimbuoy.payersim.domain.Answers;
import io.claimbuoy.payersim.domain.Answers.Checked;
import io.claimbuoy.payersim.domain.AuthorizationQuestion;
import io.claimbuoy.payersim.domain.EligibilityQuestion;
import io.claimbuoy.payersim.domain.EligibilityReply;
import io.claimbuoy.payersim.domain.Scenario;
import io.claimbuoy.payersim.domain.SentClaim;
import io.claimbuoy.payersim.domain.SentEnvelope;
import io.claimbuoy.payersim.domain.StatusQuestion;
import io.claimbuoy.payersim.domain.StatusReply;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

public class PartnerDesk {

  public record Receipt(Taken file, boolean replayed) {}

  private static final String ANSWERS = "FA";

  private final Mailbox mailbox;
  private final ClaimStore claims;
  private final TransactionTemplate transaction;
  private final Clock clock;
  private final Duration answerAfter;
  private final Silence silence;
  private final AuthorizationDesk authorizations;
  private final Adjudication adjudication;

  public PartnerDesk(
      Mailbox mailbox,
      ClaimStore claims,
      TransactionTemplate transaction,
      Clock clock,
      Duration answerAfter,
      Silence silence,
      AuthorizationDesk authorizations,
      Adjudication adjudication) {
    this.mailbox = mailbox;
    this.claims = claims;
    this.transaction = transaction;
    this.clock = clock;
    this.answerAfter = answerAfter;
    this.silence = silence;
    this.authorizations = authorizations;
    this.adjudication = adjudication;
  }

  public Receipt take(String partner, String name, byte[] body) {
    SentEnvelope sent =
        SentEnvelope.read(body)
            .orElseThrow(() -> new Refusal(422, "file-unreadable", "This is not an X12 file."));
    return transaction.execute(
        status -> {
          mailbox.open(partner);
          Optional<Taken> fresh =
              mailbox.take(partner, name, sent.sender(), sent.controlNumber(), body);
          if (fresh.isPresent()) {
            if (!answer(partner, sent)) {
              List<Checked> checked = claims.keep(partner, fresh.get().id(), SentClaim.read(body));
              answerAtFrontDoor(partner, sent, checked);
              adjudication.pay(partner, sent, body, checked);
            }
            return new Receipt(fresh.get(), false);
          }
          Taken first = mailbox.taken(partner, sent.sender(), sent.controlNumber()).orElseThrow();
          if (!first.sha256().equals(Signature.sha256(body))) {
            throw new Refusal(
                409,
                "control-number-reused",
                "Another file with this sender and control number is here already.");
          }
          return new Receipt(first, true);
        });
  }

  public byte[] ask(String partner, byte[] body) {
    Optional<AuthorizationQuestion> wish = AuthorizationQuestion.read(body);
    if (wish.isPresent()) {
      return authorizations.askX12(partner, wish.get(), body);
    }
    Optional<StatusQuestion> claim = StatusQuestion.read(body);
    if (claim.isPresent()) {
      return askStatus(partner, claim.get(), body);
    }
    EligibilityQuestion question =
        EligibilityQuestion.read(body)
            .orElseThrow(() -> new Refusal(422, "question-unreadable", "This is not a question."));
    SentEnvelope sent = question.envelope();
    transaction.executeWithoutResult(status -> keep(partner, "270", sent, body));
    if (question.scenario() == Scenario.NO_ANSWER_IN_TIME) {
      throw silence.keep();
    }
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    int number = transaction.execute(status -> mailbox.nextControlNumber());
    return EligibilityReply.to(question, number, now, now.toLocalDate()).getBytes(US_ASCII);
  }

  private byte[] askStatus(String partner, StatusQuestion question, byte[] body) {
    transaction.executeWithoutResult(status -> keep(partner, "276", question.envelope(), body));
    if (Scenario.of(question.memberId()) == Scenario.NO_ANSWER_IN_TIME) {
      throw silence.keep();
    }
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    int number = transaction.execute(status -> mailbox.nextControlNumber());
    return StatusReply.to(
            question, claims.newest(partner, question.memberId(), question.pcn()), number, now)
        .getBytes(US_ASCII);
  }

  private void keep(String partner, String kind, SentEnvelope sent, byte[] body) {
    mailbox.open(partner);
    mailbox.take(
        partner,
        "%s-%09d.txt".formatted(kind, sent.controlNumber()),
        sent.sender(),
        sent.controlNumber(),
        body);
  }

  private boolean answer(String partner, SentEnvelope sent) {
    boolean refused = mailbox.rejectsEnvelopes(partner);
    if (!refused && sent.groups().stream().allMatch(group -> group.type().equals(ANSWERS))) {
      return false;
    }
    int number = mailbox.nextControlNumber();
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    String text =
        refused ? Answers.envelopeRefused(sent, number, now) : Answers.accepted(sent, number, now);
    mailbox.answerLater(
        partner,
        new Later(
            refused ? "ENVELOPE_REFUSAL" : "SYNTAX_ANSWER",
            clock.instant().plus(answerAfter),
            (refused ? "ta1-%09d.txt" : "999-%09d.txt").formatted(number),
            text.getBytes(US_ASCII)));
    return refused;
  }

  private void answerAtFrontDoor(String partner, SentEnvelope sent, List<Checked> checked) {
    if (checked.isEmpty()) {
      return;
    }
    int number = mailbox.nextControlNumber();
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    mailbox.answerLater(
        partner,
        new Later(
            "FRONT_DOOR_ANSWER",
            clock.instant().plus(answerAfter.multipliedBy(2)),
            "277-%09d.txt".formatted(number),
            Answers.frontDoor(sent, checked, number, now).getBytes(US_ASCII)));
  }

  public Optional<Taken> byNumber(String partner, int controlNumber) {
    return mailbox.takenByNumber(partner, controlNumber);
  }

  public Optional<Taken> byName(String partner, String name) {
    return mailbox.takenByName(partner, name);
  }

  public List<Offered> offered(String partner) {
    return mailbox.offered(partner);
  }

  public byte[] content(String partner, UUID id) {
    return mailbox.content(partner, id).orElseThrow(PartnerDesk::noSuchFile);
  }

  public void confirm(String partner, UUID id) {
    if (!mailbox.confirm(partner, id)) {
      throw noSuchFile();
    }
  }

  private static Refusal noSuchFile() {
    return new Refusal(404, "file-unknown", "There is no such file in this mailbox.");
  }
}
