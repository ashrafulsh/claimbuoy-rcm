package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Conversation.Read;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.edi.domain.Reading.ClaimStatus;
import io.claimbuoy.edi.domain.StatusFindings;
import io.claimbuoy.x12.X12Event.StatusAnswer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

final class StatusReading {

  private static final int MOST_STATUSES = 100;

  private StatusReading() {}

  static Read<StatusFindings> of(byte[] content, Partner.Details partner, String trace, String pcn)
      throws IOException {
    Reading reading = FileReading.of(new ByteArrayInputStream(content));
    Optional<RawFile.Reason> trouble = reading.trouble(partner, Set.of());
    List<StatusAnswer> answers =
        trouble.isPresent() ? List.of() : AcceptedSets.of(content, StatusAnswer.class);
    return new Read<>(
        reading,
        trouble,
        answers.stream()
            .filter(one -> one.answer().reference().equals(trace))
            .filter(
                one ->
                    one.patientControlNumber().isEmpty()
                        || one.patientControlNumber().equalsIgnoreCase(pcn))
            .filter(one -> !one.answer().statuses().isEmpty())
            .max(Comparator.comparing(StatusReading::day))
            .map(StatusReading::findings)
            .orElseGet(StatusFindings::unclear));
  }

  private static LocalDate day(StatusAnswer one) {
    return Optional.ofNullable(one.answer().statusDate()).orElse(LocalDate.MIN);
  }

  private static StatusFindings findings(StatusAnswer one) {
    String known = one.answer().payerClaimNumber();
    return new StatusFindings(
        StatusFindings.State.ANSWERED,
        null,
        known.isEmpty() ? null : known,
        one.answer().statusDate(),
        Math.max(0, one.paidCents()),
        one.answer().statuses().stream()
            .map(
                said ->
                    new ClaimStatus(
                        said.category().toUpperCase(Locale.ROOT),
                        said.status().toUpperCase(Locale.ROOT),
                        said.entity().toUpperCase(Locale.ROOT)))
            .distinct()
            .limit(MOST_STATUSES)
            .toList());
  }
}
