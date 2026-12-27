package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.InquiryStore.Kind;
import io.claimbuoy.edi.domain.Findings.Trouble;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.StatusFindings;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.x12.Envelope;
import io.claimbuoy.x12.StatusFileWriter;
import io.claimbuoy.x12.StatusQuestion;
import io.claimbuoy.x12.X12Event.StatusAsked;
import java.io.IOException;
import java.io.OutputStream;
import java.util.UUID;
import java.util.function.Supplier;

@NotAudited(because = "billing has the entry of the person who asks")
public class StatusInquiries extends Conversation<StatusQuestion, StatusFindings> {

  private final StatusQuestions questions;
  private final StatusEvents events;

  public StatusInquiries(InquiryDesk desk, StatusQuestions questions, StatusEvents events) {
    super(new Form(Kind.STATUS, "276", "277", "005010X212"), desk);
    this.questions = questions;
    this.events = events;
  }

  public StatusFindings ask(UUID inquiry, UUID claim, String trace) {
    return asked(new Case(inquiry, claim, trace), question(inquiry));
  }

  public void askAgain(UUID inquiry, UUID claim, String trace) {
    askedAgain(new Case(inquiry, claim, trace), question(inquiry));
  }

  private Supplier<Wanted<StatusQuestion>> question(UUID inquiry) {
    return () -> {
      StatusQuestions.Asked asked = questions.status(inquiry);
      return new Wanted<>(asked.practice(), asked.payer(), asked.question());
    };
  }

  @Override
  void write(StatusQuestion question, OutputStream out, Envelope envelope) throws IOException {
    new StatusFileWriter().write(out, envelope, question);
  }

  @Override
  Read<StatusFindings> read(Partner partner, byte[] question, byte[] answer) throws IOException {
    StatusQuestion one = asked(question, StatusAsked.class).question();
    return StatusReading.of(answer, partner.details(), one.trace(), one.patientControlNumber());
  }

  @Override
  StatusFindings failed(Trouble trouble) {
    return StatusFindings.failed(trouble);
  }

  @Override
  void tell(Case about, UUID practice, StatusFindings findings) {
    events.reported(about.subject(), about.key(), practice, findings);
  }
}
