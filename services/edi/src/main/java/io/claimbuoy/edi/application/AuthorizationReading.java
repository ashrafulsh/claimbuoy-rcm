package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.AuthorizationFindings;
import io.claimbuoy.edi.domain.AuthorizationFindings.Line;
import io.claimbuoy.edi.domain.AuthorizationFindings.Period;
import io.claimbuoy.edi.domain.AuthorizationFindings.Said;
import io.claimbuoy.edi.domain.AuthorizationFindings.Service;
import io.claimbuoy.x12.X12Event.AuthorizationAnswer;
import io.claimbuoy.x12.X12Event.Decision;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import io.claimbuoy.x12.X12Event.TransactionStart;
import io.claimbuoy.x12.X12Handler;
import io.claimbuoy.x12.X12Reader;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

final class AuthorizationReading {

  private static final int AT_ONCE = 1_000;

  private AuthorizationReading() {}

  static Set<String> known(InputStream content, UnaryOperator<Set<String>> amongOurs) {
    Set<String> known = new HashSet<>();
    Set<String> fresh = new HashSet<>();
    read(
        content,
        event -> {
          if (event instanceof AuthorizationAnswer answer) {
            fresh.addAll(answer.traces());
          }
          if (fresh.size() >= AT_ONCE) {
            known.addAll(amongOurs.apply(fresh));
            fresh.clear();
          }
        });
    if (!fresh.isEmpty()) {
      known.addAll(amongOurs.apply(fresh));
    }
    return known;
  }

  static List<AuthorizationAnswer> accepted(
      InputStream content, Predicate<AuthorizationAnswer> isWanted) {
    List<AuthorizationAnswer> accepted = new ArrayList<>();
    List<AuthorizationAnswer> ofTheSet = new ArrayList<>();
    read(
        content,
        event -> {
          switch (event) {
            case TransactionStart _ -> ofTheSet.clear();
            case AuthorizationAnswer answer when isWanted.test(answer) -> ofTheSet.add(answer);
            case TransactionEnd end -> {
              if (end.accepted()) {
                accepted.addAll(ofTheSet);
              }
            }
            default -> {}
          }
        });
    return accepted;
  }

  private static void read(InputStream content, X12Handler handler) {
    try {
      new X12Reader().read(content, handler);
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
  }

  static AuthorizationFindings toOurQuestion(InputStream content, String trace) {
    return only(possible(content, trace));
  }

  static List<String> texts(InputStream content, String trace) {
    List<AuthorizationAnswer> possible = possible(content, trace);
    AuthorizationFindings named = about(possible, trace);
    return (named.texts().isEmpty() ? only(possible) : named).texts();
  }

  private static List<AuthorizationAnswer> possible(InputStream content, String trace) {
    return accepted(
        content,
        answer ->
            answer.traces().contains(trace)
                || answer.traces().isEmpty() && !answer.refusals().isEmpty());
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
        answer.messages(),
        Period.of(answer.from(), answer.to()));
  }

  private static String action(Decision decision) {
    return decision == null ? null : decision.action();
  }
}
