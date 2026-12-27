package io.claimbuoy.x12;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public sealed interface X12Event
    permits Issue,
        TaOne,
        X12Event.InterchangeStart,
        X12Event.InterchangeEnd,
        X12Event.GroupEnd,
        X12Event.TransactionStart,
        X12Event.TransactionEnd,
        X12Event.ClaimHeader,
        X12Event.SubmittedClaim,
        X12Event.RemitHeader,
        X12Event.RemitClaim,
        X12Event.RemitProviderAdjustments,
        X12Event.AckTransaction,
        X12Event.AckGroup,
        X12Event.AckClaim,
        X12Event.EligibilityAsked,
        X12Event.EligibilityAnswer,
        X12Event.AuthorizationAsked,
        X12Event.AuthorizationAnswer,
        X12Event.StatusAsked,
        X12Event.StatusAnswer {

  record InterchangeStart(Envelope envelope) implements X12Event {}

  record InterchangeEnd(int controlNumber, boolean accepted) implements X12Event {}

  record GroupEnd(int groupControl, boolean accepted) implements X12Event {}

  record TransactionStart(int groupControl, String type, String setControl, String version)
      implements X12Event {}

  record TransactionEnd(String type, String setControl, boolean accepted) implements X12Event {}

  record ClaimHeader(ClaimFile.Header header) implements X12Event {}

  record SubmittedClaim(int position, Claim claim) implements X12Event {}

  record RemitHeader(
      String payerName,
      String payerId,
      String payerCode,
      String payeeName,
      String payeeId,
      long paidCents,
      String method,
      String trace,
      LocalDate paymentDate)
      implements X12Event {}

  record RemitClaim(
      int position,
      String patientControlNumber,
      String status,
      long chargeCents,
      long paidCents,
      long patientCents,
      String payerClaimNumber,
      String frequency,
      String patientLastName,
      String patientFirstName,
      String memberId,
      List<Adjustment> adjustments,
      List<RemitLine> lines)
      implements X12Event {
    public RemitClaim {
      adjustments = List.copyOf(adjustments);
      lines = List.copyOf(lines);
    }

    @Override
    public String toString() {
      return "RemitClaim[position=" + position + ", lines=" + lines.size() + "]";
    }
  }

  record RemitLine(
      String lineId,
      LocalDate serviceDate,
      String code,
      List<String> modifiers,
      long chargeCents,
      long paidCents,
      String paidUnits,
      List<Adjustment> adjustments,
      List<String> remarks) {
    public RemitLine {
      modifiers = List.copyOf(modifiers);
      adjustments = List.copyOf(adjustments);
      remarks = List.copyOf(remarks);
    }

    @Override
    public String toString() {
      return "RemitLine[]";
    }
  }

  record Adjustment(String group, String reason, long cents, String quantity) {}

  record RemitProviderAdjustments(
      String providerId, LocalDate periodEnd, List<ProviderAdjustment> entries)
      implements X12Event {
    public RemitProviderAdjustments {
      entries = List.copyOf(entries);
    }
  }

  record ProviderAdjustment(String reason, String reference, long cents) {}

  record AckTransaction(
      int groupControl,
      String type,
      String setControl,
      String code,
      List<String> reasons,
      List<AckIssue> issues)
      implements X12Event {
    public AckTransaction {
      reasons = List.copyOf(reasons);
      issues = List.copyOf(issues);
    }
  }

  record AckIssue(String segment, int position, String loop, String code, int element, int part) {}

  record AckGroup(
      int groupControl, String code, int included, int received, int accepted, List<String> reasons)
      implements X12Event {
    public AckGroup {
      reasons = List.copyOf(reasons);
    }
  }

  record AckClaim(
      String payerId,
      String level,
      String reference,
      LocalDate statusDate,
      String payerClaimNumber,
      long chargeCents,
      List<ClaimStatus> statuses)
      implements X12Event {
    public AckClaim {
      statuses = List.copyOf(statuses);
    }
  }

  record ClaimStatus(String category, String status, String entity, String lineId) {}

  record EligibilityAsked(EligibilityQuestion question) implements X12Event {}

  record EligibilityAnswer(
      String level,
      List<String> traces,
      String memberId,
      List<Period> periods,
      List<String> refusals,
      List<Benefit> benefits)
      implements X12Event {
    public EligibilityAnswer {
      traces = List.copyOf(traces);
      periods = List.copyOf(periods);
      refusals = List.copyOf(refusals);
      benefits = List.copyOf(benefits);
    }

    @Override
    public String toString() {
      return "EligibilityAnswer[level=" + level + ", benefits=" + benefits.size() + "]";
    }
  }

  record Benefit(
      String kind,
      String covered,
      List<String> serviceTypes,
      String period,
      Long cents,
      BigDecimal share,
      String inNetwork,
      String procedure,
      List<Period> periods,
      List<String> messages) {
    public Benefit {
      serviceTypes = List.copyOf(serviceTypes);
      periods = List.copyOf(periods);
      messages = List.copyOf(messages);
    }

    @Override
    public String toString() {
      return "Benefit[kind=" + kind + "]";
    }
  }

  record Period(String kind, LocalDate from, LocalDate to) {}

  record AuthorizationAsked(AuthorizationRequest request) implements X12Event {}

  record AuthorizationAnswer(
      List<String> traces,
      Decision decision,
      List<String> refusals,
      List<String> messages,
      List<ServiceAnswer> services,
      LocalDate from,
      LocalDate to)
      implements X12Event {
    public AuthorizationAnswer {
      traces = List.copyOf(traces);
      refusals = List.copyOf(refusals);
      messages = List.copyOf(messages);
      services = List.copyOf(services);
    }

    @Override
    public String toString() {
      return "AuthorizationAnswer[services=" + services.size() + "]";
    }
  }

  record Decision(String action, String number, String reason) {}

  record StatusAsked(StatusQuestion question) implements X12Event {}

  record StatusAnswer(AckClaim answer, String patientControlNumber, long paidCents)
      implements X12Event {}

  record ServiceAnswer(
      String code, Integer units, LocalDate from, LocalDate to, Decision decision) {}
}
