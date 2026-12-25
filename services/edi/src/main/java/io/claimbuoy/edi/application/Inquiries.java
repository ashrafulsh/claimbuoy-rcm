package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.application.InquiryStore.Inquiry;
import io.claimbuoy.edi.application.InquiryStore.State;
import io.claimbuoy.edi.application.PartnerStore.Counter;
import io.claimbuoy.edi.application.Questions.Wish;
import io.claimbuoy.edi.domain.FileId;
import io.claimbuoy.edi.domain.Findings;
import io.claimbuoy.edi.domain.Findings.Trouble;
import io.claimbuoy.edi.domain.Findings.Words;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Problems;
import io.claimbuoy.x12.ContentException;
import io.claimbuoy.x12.EligibilityFileWriter;
import io.claimbuoy.x12.EligibilityQuestion;
import io.claimbuoy.x12.Envelope;
import io.claimbuoy.x12.X12Event.EligibilityAsked;
import io.claimbuoy.x12.X12Reader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "billing has the entry of the person who asks")
public class Inquiries {

  private static final class NotAskable extends RuntimeException {
    private final Trouble trouble;

    NotAskable(Trouble trouble) {
      super(trouble.name(), null, false, false);
      this.trouble = trouble;
    }
  }

  private static final int MOST_TRIES = 4;
  private static final Duration LONGEST_CALL = Duration.ofSeconds(25);
  private static final Duration BETWEEN_LOOKS = Duration.ofMillis(200);
  private static final String SET = "270";
  private static final String VERSION = "005010X279A1";
  private static final String ONLY_SET = "0001";

  private final InquiryStore store;
  private final PartnerStore partners;
  private final FileStore files;
  private final Exchange exchange;
  private final Questions questions;
  private final InquiryEvents events;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public Inquiries(
      InquiryStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      Questions questions,
      InquiryEvents events,
      TransactionTemplate transaction,
      Clock clock) {
    this.store = store;
    this.partners = partners;
    this.files = files;
    this.exchange = exchange;
    this.questions = questions;
    this.events = events;
    this.transaction = transaction;
    this.clock = clock;
  }

  public Findings ask(Wish wish) {
    return asked(wish.check(), wish.question().trace(), () -> wish);
  }

  public void askAgain(UUID check, String trace) {
    try {
      asked(check, trace, () -> questions.of(check));
    } catch (PartnerAway | PartnerRefused silent) {
      transaction.executeWithoutResult(status -> giveUpInTime(trace, silent));
      throw silent;
    }
  }

  private void giveUpInTime(String trace, RuntimeException silent) {
    Inquiry inquiry = store.byTrace(trace).orElseThrow();
    if (store.unanswered(inquiry.id(), silent.getMessage(), MOST_TRIES) == MOST_TRIES) {
      events.answered(inquiry.check(), inquiry.practice(), Findings.failed(Trouble.NO_ANSWER));
    }
  }

  public Words words(UUID check) {
    Inquiry inquiry =
        transaction
            .execute(status -> store.byCheck(check))
            .filter(one -> one.state() == State.ANSWERED)
            .orElseThrow(Problems::notFound);
    return reread(inquiry).words();
  }

  private Findings asked(UUID check, String trace, Supplier<Wish> wish) {
    try {
      Inquiry inquiry =
          transaction.execute(status -> store.byTrace(trace)).orElseGet(() -> begin(wish.get()));
      if (!inquiry.check().equals(check)) {
        throw Problems.notFound();
      }
      return inquiry.state() == State.ANSWERED ? reread(inquiry) : asked(inquiry);
    } catch (NotAskable refused) {
      Findings failed = Findings.failed(refused.trouble);
      transaction.executeWithoutResult(status -> events.answered(check, null, failed));
      return failed;
    }
  }

  private Inquiry begin(Wish wish) {
    String trace = wish.question().trace();
    return transaction.execute(
        status -> {
          Partner partner =
              partners.ofPayer(wish.payer()).orElseThrow(() -> new NotAskable(Trouble.NO_PARTNER));
          store
              .open(partner.id(), wish.practice(), trace, wish.check())
              .ifPresent(id -> store.written(id, written(partner, wish.question())));
          return store.byTrace(trace).orElseThrow();
        });
  }

  private UUID written(Partner partner, EligibilityQuestion question) {
    Instant now = clock.instant();
    int number = partners.take(partner.id(), Counter.ISA, 1).at(0);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      new EligibilityFileWriter()
          .write(
              out,
              new Envelope(
                  partner.details().senderId(),
                  partner.details().receiverId(),
                  LocalDateTime.ofInstant(now, ZoneOffset.UTC),
                  number,
                  false),
              question);
    } catch (ContentException notWritable) {
      throw new NotAskable(Trouble.NOT_WRITABLE);
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
    byte[] content = out.toByteArray();
    return files
        .prepare(
            List.of(
                new FileStore.Outgoing(
                    partner.id(),
                    "270-%09d.txt".formatted(number),
                    StoredContent.sha256().digest(content),
                    content,
                    partner.details().senderId(),
                    partner.details().receiverId(),
                    number,
                    now,
                    List.of(new Reading.Set(number, SET, ONLY_SET, VERSION, true, List.of())))))
        .getFirst();
  }

  private Findings asked(Inquiry inquiry) {
    if (Boolean.FALSE.equals(
        transaction.execute(status -> store.claim(inquiry.id(), LONGEST_CALL)))) {
      return answerOfTheOtherCall(inquiry);
    }
    try {
      return sent(inquiry);
    } finally {
      transaction.executeWithoutResult(status -> store.release(inquiry.id()));
    }
  }

  private Findings answerOfTheOtherCall(Inquiry inquiry) {
    Inquiry now = inquiry;
    do {
      LockSupport.parkNanos(BETWEEN_LOOKS.toNanos());
      now = transaction.execute(status -> store.byCheck(inquiry.check())).orElseThrow();
    } while (now.isBeingAsked() && now.state() != State.ANSWERED);
    if (now.state() == State.ANSWERED) {
      return reread(now);
    }
    throw new PartnerAway("the call before got no answer", null);
  }

  private Findings sent(Inquiry inquiry) {
    Partner partner =
        transaction
            .execute(status -> partners.find(inquiry.partner()))
            .filter(one -> one.details().status() == Partner.Status.ACTIVE)
            .orElseThrow(() -> new NotAskable(Trouble.NO_PARTNER));
    String secret = transaction.execute(status -> partners.secret(partner.id())).orElseThrow();
    byte[] question = content(inquiry.request());
    byte[] answer = exchange.ask(Exchange.line(partner, secret), question);
    EligibilityReading read = read(partner, question, answer);
    transaction.executeWithoutResult(status -> keep(inquiry, partner, answer, read));
    return read.findings();
  }

  private void keep(Inquiry inquiry, Partner partner, byte[] answer, EligibilityReading read) {
    UUID stored =
        files.keepAnswer(
            FileId.at(clock.instant()),
            partner.id(),
            answer,
            read.reading(),
            read.trouble().orElse(null));
    if (store.answered(inquiry.id(), stored)) {
      files.answered(inquiry.request());
      events.answered(inquiry.check(), inquiry.practice(), read.findings());
    }
  }

  private Findings reread(Inquiry inquiry) {
    Partner partner = transaction.execute(status -> partners.find(inquiry.partner())).orElseThrow();
    return read(partner, content(inquiry.request()), content(inquiry.response())).findings();
  }

  private byte[] content(UUID file) {
    return transaction.execute(status -> files.chunk(file, 0)).orElseThrow();
  }

  private static EligibilityReading read(Partner partner, byte[] question, byte[] answer) {
    List<EligibilityQuestion> asked = new ArrayList<>();
    try {
      new X12Reader()
          .read(
              new ByteArrayInputStream(question),
              event -> {
                if (event instanceof EligibilityAsked(EligibilityQuestion one)) {
                  asked.add(one);
                }
              });
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
    EligibilityQuestion one = asked.getFirst();
    return EligibilityReading.of(
        answer, partner.details(), one.trace(), one.memberId(), one.serviceType(), one.onDate());
  }
}
