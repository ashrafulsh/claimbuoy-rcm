package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.InquiryStore.Kind;
import io.claimbuoy.edi.application.Questions.Wish;
import io.claimbuoy.edi.domain.Findings;
import io.claimbuoy.edi.domain.Findings.Trouble;
import io.claimbuoy.edi.domain.Findings.Words;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Problems;
import io.claimbuoy.x12.EligibilityFileWriter;
import io.claimbuoy.x12.EligibilityQuestion;
import io.claimbuoy.x12.Envelope;
import io.claimbuoy.x12.X12Event.EligibilityAsked;
import java.io.IOException;
import java.io.OutputStream;
import java.util.UUID;

@NotAudited(because = "billing has the entry of the person who asks")
public class Inquiries extends Conversation<EligibilityQuestion, Findings> {

  private final Questions questions;
  private final InquiryEvents events;

  public Inquiries(InquiryDesk desk, Questions questions, InquiryEvents events) {
    super(new Form(Kind.ELIGIBILITY, "270", "271", "005010X279A1"), desk);
    this.questions = questions;
    this.events = events;
  }

  public Findings ask(Wish wish) {
    return asked(about(wish.check(), wish.question().trace()), () -> wanted(wish));
  }

  public void askAgain(UUID check, String trace) {
    askedAgain(about(check, trace), () -> wanted(questions.of(check)));
  }

  public Words words(UUID check) {
    return answered(check).orElseThrow(Problems::notFound).words();
  }

  @Override
  void write(EligibilityQuestion question, OutputStream out, Envelope envelope) throws IOException {
    new EligibilityFileWriter().write(out, envelope, question);
  }

  @Override
  Read<Findings> read(Partner partner, byte[] question, byte[] answer) throws IOException {
    EligibilityQuestion one = asked(question, EligibilityAsked.class).question();
    EligibilityReading read =
        EligibilityReading.of(
            answer,
            partner.details(),
            one.trace(),
            one.memberId(),
            one.serviceType(),
            one.onDate());
    return new Read<>(read.reading(), read.trouble(), read.findings());
  }

  @Override
  Findings failed(Trouble trouble) {
    return Findings.failed(trouble);
  }

  @Override
  void tell(Case about, UUID practice, Findings findings) {
    events.answered(about.subject(), practice, findings);
  }

  private static Case about(UUID check, String trace) {
    return new Case(check, check, trace);
  }

  private static Wanted<EligibilityQuestion> wanted(Wish wish) {
    return new Wanted<>(wish.practice(), wish.payer(), wish.question());
  }
}
