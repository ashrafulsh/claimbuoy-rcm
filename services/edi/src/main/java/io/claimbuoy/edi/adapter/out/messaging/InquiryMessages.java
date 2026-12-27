package io.claimbuoy.edi.adapter.out.messaging;

import io.claimbuoy.edi.application.AuthorizationEvents;
import io.claimbuoy.edi.application.InquiryEvents;
import io.claimbuoy.edi.application.StatusEvents;
import io.claimbuoy.edi.domain.AuthorizationFindings;
import io.claimbuoy.edi.domain.Findings;
import io.claimbuoy.edi.domain.Reading.ClaimStatus;
import io.claimbuoy.edi.domain.StatusFindings;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class InquiryMessages implements InquiryEvents, AuthorizationEvents, StatusEvents {

  private record EligibilityAnswered(
      UUID checkId,
      Findings.State state,
      Findings.Trouble trouble,
      Long copayCents,
      BigDecimal coinsurance,
      Long deductibleTotalCents,
      Long deductibleLeftCents,
      LocalDate endedOn,
      boolean otherMember,
      boolean texts,
      List<String> refusals,
      List<Findings.Benefit> benefits) {}

  private record Line(String code, Integer units, LocalDate firstDay, LocalDate lastDay) {}

  private record AuthorizationAnswered(
      UUID authorizationId,
      AuthorizationFindings.State state,
      AuthorizationFindings.Trouble trouble,
      String number,
      String reasonCode,
      boolean texts,
      List<Line> lines,
      LocalDate firstDay,
      LocalDate lastDay) {}

  private record ClaimStatusReported(
      UUID inquiryId,
      UUID claimId,
      StatusFindings.State state,
      Findings.Trouble trouble,
      String payerClaimNumber,
      LocalDate date,
      Long paidCents,
      List<ClaimStatus> statuses) {}

  private static final String TOPIC = "cb.edi.answer.v1";

  private final Outbox outbox;

  InquiryMessages(Outbox outbox) {
    this.outbox = outbox;
  }

  @Override
  public void answered(UUID check, UUID practice, Findings findings) {
    outbox.publish(
        List.of(
            new Message(
                TOPIC,
                "EligibilityAnswered",
                check,
                practice,
                new EligibilityAnswered(
                    check,
                    findings.state(),
                    findings.trouble(),
                    findings.copayCents(),
                    findings.coinsurance(),
                    findings.deductibleTotalCents(),
                    findings.deductibleLeftCents(),
                    findings.endedOn(),
                    findings.otherMember(),
                    !findings.words().texts().isEmpty(),
                    findings.refusals(),
                    findings.benefits()))));
  }

  @Override
  public void reported(UUID inquiry, UUID claim, UUID practice, StatusFindings said) {
    outbox.publish(
        List.of(
            new Message(
                TOPIC,
                "ClaimStatusReported",
                claim,
                practice,
                new ClaimStatusReported(
                    inquiry,
                    claim,
                    said.state(),
                    said.trouble(),
                    said.payerClaimNumber(),
                    said.date(),
                    said.paidCents(),
                    said.statuses()))));
  }

  @Override
  public void authorizations(List<Answered> answers) {
    outbox.publish(
        answers.stream()
            .map(
                one ->
                    new Message(
                        TOPIC,
                        "AuthorizationAnswered",
                        one.authorization(),
                        one.practice(),
                        answered(one.authorization(), one.findings())))
            .toList());
  }

  private static AuthorizationAnswered answered(UUID authorization, AuthorizationFindings said) {
    return new AuthorizationAnswered(
        authorization,
        said.state(),
        said.trouble(),
        said.number(),
        said.reasonCode(),
        !said.texts().isEmpty(),
        said.lines().stream()
            .map(line -> new Line(line.code(), line.units(), line.first(), line.last()))
            .toList(),
        said.whole() == null ? null : said.whole().first(),
        said.whole() == null ? null : said.whole().last());
  }
}
