package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.AuthorizationFindings;
import io.claimbuoy.edi.domain.AuthorizationFindings.Line;
import io.claimbuoy.edi.domain.AuthorizationFindings.Said;
import io.claimbuoy.edi.domain.AuthorizationFindings.Service;
import io.claimbuoy.x12.X12Event.AuthorizationAnswer;
import io.claimbuoy.x12.X12Event.Decision;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import io.claimbuoy.x12.X12Event.TransactionStart;
import io.claimbuoy.x12.X12Reader;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.stream.Stream;

final class AuthorizationReading {

  private AuthorizationReading() {}

  static List<AuthorizationAnswer> accepted(InputStream content) {
    List<AuthorizationAnswer> accepted = new ArrayList<>();
    List<AuthorizationAnswer> ofTheSet = new ArrayList<>();
    try {
      new X12Reader()
          .read(
              content,
              event -> {
                switch (event) {
                  case TransactionStart _ -> ofTheSet.clear();
                  case AuthorizationAnswer answer -> ofTheSet.add(answer);
                  case TransactionEnd end -> {
                    if (end.accepted()) {
                      accepted.addAll(ofTheSet);
                    }
                  }
                  default -> {}
                }
              });
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
    return accepted;
  }

  static AuthorizationFindings toOurQuestion(List<AuthorizationAnswer> all, String trace) {
    return only(
        all.stream()
            .filter(
                answer ->
                    answer.traces().contains(trace)
                        || answer.traces().isEmpty() && !answer.refusals().isEmpty())
            .toList());
  }

  static AuthorizationFindings about(List<AuthorizationAnswer> all, String trace) {
    return only(all.stream().filter(answer -> answer.traces().contains(trace)).toList());
  }

  private static AuthorizationFindings only(List<AuthorizationAnswer> ours) {
    return AuthorizationFindings.of(ours.size() == 1 ? said(ours.getFirst()) : Said.nothing());
  }

  private static Said said(AuthorizationAnswer answer) {
    List<Decision> decisions =
        Stream.concat(
                Stream.of(answer.decision() == null ? new Decision("", "", "") : answer.decision()),
                answer.services().stream().map(service -> service.decision()))
            .filter(Objects::nonNull)
            .toList();
    return new Said(
        action(answer.decision()),
        decisions.stream().map(Decision::number).filter(Predicate.not(String::isBlank)).toList(),
        decisions.stream().map(Decision::reason).toList(),
        answer.services().stream()
            .map(
                one ->
                    new Service(
                        new Line(one.code(), one.units(), one.from(), one.to()),
                        action(one.decision())))
            .toList(),
        answer.refusals(),
        answer.messages());
  }

  private static String action(Decision decision) {
    return decision == null ? null : decision.action();
  }
}
