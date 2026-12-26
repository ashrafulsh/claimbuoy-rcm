package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.application.FileStore.Outgoing;
import io.claimbuoy.edi.application.InquiryStore.Inquiry;
import io.claimbuoy.edi.application.InquiryStore.Kind;
import io.claimbuoy.edi.application.InquiryStore.State;
import io.claimbuoy.edi.application.PartnerStore.Counter;
import io.claimbuoy.edi.domain.FileId;
import io.claimbuoy.edi.domain.Findings.Trouble;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Problems;
import io.claimbuoy.x12.ContentException;
import io.claimbuoy.x12.Envelope;
import io.claimbuoy.x12.X12Event;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "billing has the entry of the person who asks")
abstract class Conversation<Q, F> {

  record Form(Kind kind, String question, String answer, String version) {}

  record Case(UUID subject, UUID key, String trace) {}

  record Wanted<Q>(UUID practice, UUID payer, Q question) {}

  record Read<F>(Reading reading, Optional<RawFile.Reason> trouble, F findings) {}

  private static final class NotAskable extends RuntimeException {
    private final Trouble trouble;

    NotAskable(Trouble trouble) {
      super(trouble.name(), null, false, false);
      this.trouble = trouble;
    }
  }

  static final int MOST_TRIES = 4;
  private static final int FIRST = 0;
  static final Duration LONGEST_CALL = Duration.ofSeconds(25);
  private static final Duration BETWEEN_LOOKS = Duration.ofMillis(200);
  private static final String ONLY_SET = "0001";

  private final Form form;
  private final InquiryStore store;
  private final PartnerStore partners;
  private final FileStore files;
  private final Exchange exchange;
  private final TransactionTemplate transaction;
  private final Clock clock;

  Conversation(Form form, InquiryDesk desk) {
    this.form = form;
    this.store = desk.store();
    this.partners = desk.partners();
    this.files = desk.files();
    this.exchange = desk.exchange();
    this.transaction = desk.transaction();
    this.clock = desk.clock();
  }

  abstract void write(Q question, OutputStream out, Envelope envelope) throws IOException;

  abstract Read<F> read(Partner partner, byte[] question, byte[] answer) throws IOException;

  abstract F failed(Trouble trouble);

  abstract void tell(Case about, UUID practice, F findings);

  final void askedAgain(Case about, Supplier<Wanted<Q>> wanted) {
    try {
      asked(about, wanted);
    } catch (PartnerAway | PartnerRefused silent) {
      transaction.executeWithoutResult(status -> giveUpInTime(about, silent));
      throw silent;
    }
  }

  static <T extends X12Event> T asked(byte[] question, Class<T> kind) throws IOException {
    return AcceptedSets.of(question, kind).getFirst();
  }

  final Optional<F> answered(UUID subject) {
    return transaction
        .execute(status -> store.lastOf(form.kind(), subject))
        .filter(one -> one.state() == State.ANSWERED)
        .map(this::reread);
  }

  private void giveUpInTime(Case about, RuntimeException silent) {
    Inquiry inquiry = store.byTrace(form.kind(), about.trace(), FIRST).orElseThrow();
    if (store.unanswered(inquiry.id(), silent.getMessage(), MOST_TRIES) == MOST_TRIES) {
      tell(about, inquiry.practice(), failed(Trouble.NO_ANSWER));
    }
  }

  final F asked(Case about, Supplier<Wanted<Q>> wanted) {
    try {
      Inquiry inquiry =
          transaction
              .execute(status -> store.byTrace(form.kind(), about.trace(), FIRST))
              .orElseGet(() -> begin(about, wanted.get()));
      if (!inquiry.subject().equals(about.subject())) {
        throw Problems.notFound();
      }
      return inquiry.state() == State.ANSWERED ? reread(inquiry) : asked(about, inquiry);
    } catch (NotAskable refused) {
      F failed = failed(refused.trouble);
      transaction.executeWithoutResult(status -> tell(about, null, failed));
      return failed;
    }
  }

  private Inquiry begin(Case about, Wanted<Q> wanted) {
    return transaction.execute(
        status -> {
          Partner partner =
              partners
                  .ofPayer(wanted.payer())
                  .orElseThrow(() -> new NotAskable(Trouble.NO_PARTNER));
          store
              .open(
                  form.kind(),
                  partner.id(),
                  wanted.practice(),
                  about.trace(),
                  FIRST,
                  about.subject())
              .ifPresent(id -> store.written(id, written(partner, wanted.question())));
          return store.byTrace(form.kind(), about.trace(), FIRST).orElseThrow();
        });
  }

  private UUID written(Partner partner, Q question) {
    Instant now = clock.instant();
    int number = partners.take(partner.id(), Counter.ISA, 1).at(0);
    try {
      return files
          .prepare(
              List.of(
                  Outgoing.of(
                      partner,
                      form.question(),
                      number,
                      now,
                      List.of(
                          new Reading.Set(
                              number, form.question(), ONLY_SET, form.version(), true, List.of())),
                      out -> write(question, out, envelope(partner, number, now)))))
          .getFirst();
    } catch (ContentException notWritable) {
      throw new NotAskable(Trouble.NOT_WRITABLE);
    }
  }

  static Envelope envelope(Partner partner, int number, Instant now) {
    return new Envelope(
        partner.details().senderId(),
        partner.details().receiverId(),
        LocalDateTime.ofInstant(now, ZoneOffset.UTC),
        number,
        false);
  }

  static String nameOf(String kind, Reading reading) {
    int number =
        reading.interchanges().stream()
            .mapToInt(Reading.Interchange::controlNumber)
            .findFirst()
            .orElse(0);
    return "%s-%09d.txt".formatted(kind, number);
  }

  private F asked(Case about, Inquiry inquiry) {
    if (Boolean.FALSE.equals(
        transaction.execute(status -> store.claim(inquiry.id(), LONGEST_CALL)))) {
      return answerOfTheOtherCall(inquiry);
    }
    try {
      return sent(about, inquiry);
    } finally {
      transaction.executeWithoutResult(status -> store.release(inquiry.id()));
    }
  }

  private F answerOfTheOtherCall(Inquiry inquiry) {
    Inquiry now = inquiry;
    do {
      LockSupport.parkNanos(BETWEEN_LOOKS.toNanos());
      now =
          transaction.execute(status -> store.lastOf(form.kind(), inquiry.subject())).orElseThrow();
    } while (now.isBeingAsked() && now.state() != State.ANSWERED);
    if (now.state() == State.ANSWERED) {
      return reread(now);
    }
    throw new PartnerAway("the call before got no answer", null);
  }

  private F sent(Case about, Inquiry inquiry) {
    Partner partner =
        transaction
            .execute(status -> partners.find(inquiry.partner()))
            .filter(one -> one.details().status() == Partner.Status.ACTIVE)
            .orElseThrow(() -> new NotAskable(Trouble.NO_PARTNER));
    String secret = transaction.execute(status -> partners.secret(partner.id())).orElseThrow();
    byte[] question = content(inquiry.request());
    byte[] answer = exchange.ask(Exchange.line(partner, secret), question, inquiry.isRepeated());
    Read<F> read = understood(partner, question, answer);
    transaction.executeWithoutResult(status -> keep(about, inquiry, partner, answer, read));
    return read.findings();
  }

  private void keep(Case about, Inquiry inquiry, Partner partner, byte[] answer, Read<F> read) {
    UUID stored =
        files.keepAnswer(
            FileId.at(clock.instant()),
            partner.id(),
            nameOf(form.answer(), read.reading()),
            answer,
            read.reading(),
            read.trouble().orElse(null));
    if (store.answered(inquiry.id(), stored)) {
      files.answered(inquiry.request());
      tell(about, inquiry.practice(), read.findings());
    }
  }

  private F reread(Inquiry inquiry) {
    Partner partner = transaction.execute(status -> partners.find(inquiry.partner())).orElseThrow();
    return understood(partner, content(inquiry.request()), content(inquiry.response())).findings();
  }

  private byte[] content(UUID file) {
    return transaction.execute(status -> files.chunk(file, 0)).orElseThrow();
  }

  private Read<F> understood(Partner partner, byte[] question, byte[] answer) {
    try {
      return read(partner, question, answer);
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
  }
}
