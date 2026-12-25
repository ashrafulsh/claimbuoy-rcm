package io.claimbuoy.edi.domain;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public record Reading(
    List<Interchange> interchanges, List<Answer> answers, int issues, boolean cut) {

  public record Interchange(
      String senderId,
      String receiverId,
      LocalDateTime createdAt,
      int controlNumber,
      boolean asksForAnswer,
      boolean accepted,
      List<Set> sets) {
    public Interchange {
      sets = List.copyOf(sets);
    }

    public boolean isBetween(Partner.Details partner) {
      return senderId.equals(partner.receiverId()) && receiverId.equals(partner.senderId());
    }
  }

  public record Set(
      int groupControl,
      String type,
      String control,
      String version,
      boolean accepted,
      List<String> issues) {
    public Set {
      issues = List.copyOf(issues);
    }
  }

  public record Answer(
      String kind, int controlNumber, String type, String set, String code, List<String> issues) {
    public Answer {
      issues = List.copyOf(issues);
    }
  }

  public Reading {
    interchanges = List.copyOf(interchanges);
    answers = List.copyOf(answers);
  }

  public Optional<RawFile.Reason> trouble(
      Partner.Details partner, java.util.Set<RawFile.Reason> waived) {
    if (cut) {
      return Optional.of(RawFile.Reason.TOO_MANY_PARTS);
    }
    if (interchanges.isEmpty()
        || !waived.contains(RawFile.Reason.UNREADABLE)
            && !interchanges.stream().allMatch(Interchange::accepted)) {
      return Optional.of(RawFile.Reason.UNREADABLE);
    }
    if (!waived.contains(RawFile.Reason.WRONG_PARTNER)
        && !interchanges.stream().allMatch(one -> one.isBetween(partner))) {
      return Optional.of(RawFile.Reason.WRONG_PARTNER);
    }
    return Optional.empty();
  }
}
