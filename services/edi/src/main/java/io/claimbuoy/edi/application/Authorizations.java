package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.AuthorizationEvents.Answered;
import io.claimbuoy.edi.application.AuthorizationQuestions.Asked;
import io.claimbuoy.edi.application.AuthorizationQuestions.Route;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.application.FileStore.Outgoing;
import io.claimbuoy.edi.application.InquiryStore.Inquiry;
import io.claimbuoy.edi.application.InquiryStore.Kind;
import io.claimbuoy.edi.application.InquiryStore.State;
import io.claimbuoy.edi.application.PartnerStore.Counter;
import io.claimbuoy.edi.domain.AuthorizationFindings;
import io.claimbuoy.edi.domain.AuthorizationFindings.Trouble;
import io.claimbuoy.edi.domain.FileId;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Problems;
import io.claimbuoy.x12.AuthorizationFileWriter;
import io.claimbuoy.x12.ContentException;
import io.claimbuoy.x12.X12Event.AuthorizationAnswer;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "billing has the entry of the person who asks")
public class Authorizations {

  private static final class NotAskable extends RuntimeException {
    private final Trouble trouble;

    NotAskable(Trouble trouble) {
      super(trouble.name(), null, false, false);
      this.trouble = trouble;
    }
  }

  private record Read(
      Reading reading,
      Optional<RawFile.Reason> trouble,
      String name,
      AuthorizationFindings findings) {}

  private static final String SET = "278";
  private static final String VERSION = "005010X217";
  private static final String ONLY_SET = "0001";
  private static final String SUBMIT = "/fhir/Claim/$submit";
  private static final String INQUIRE = "/fhir/Claim/$inquire";
  private static final int JSON_BEGINS = '{';

  private final InquiryStore store;
  private final PartnerStore partners;
  private final FileStore files;
  private final Exchange exchange;
  private final AuthorizationQuestions questions;
  private final AuthorizationEvents events;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public Authorizations(
      InquiryStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      AuthorizationQuestions questions,
      AuthorizationEvents events,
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

  public void ask(UUID authorization, String trace, int round) {
    Optional<Inquiry> known =
        transaction.execute(status -> store.byTrace(Kind.AUTHORIZATION, trace, round));
    if (known.filter(one -> one.state() == State.ANSWERED).isPresent()) {
      return;
    }
    Asked asked = questions.authorization(authorization);
    if (!asked.request().trace().equals(trace)) {
      throw new IllegalStateException("the trace is not the one of the request");
    }
    try {
      Inquiry inquiry = known.orElseGet(() -> begin(authorization, asked, round));
      askOnce(inquiry, asked.route(), round);
    } catch (NotAskable refused) {
      transaction.executeWithoutResult(
          status ->
              events.authorizations(
                  List.of(
                      new Answered(
                          authorization,
                          asked.practice(),
                          AuthorizationFindings.failed(refused.trouble)))));
    }
  }

  private Inquiry begin(UUID authorization, Asked asked, int round) {
    String trace = asked.request().trace();
    return transaction.execute(
        status -> {
          Partner partner =
              partners.ofPayer(asked.payer()).orElseThrow(() -> new NotAskable(Trouble.NO_PARTNER));
          store
              .open(Kind.AUTHORIZATION, partner.id(), asked.practice(), trace, round, authorization)
              .ifPresent(id -> store.written(id, written(partner, asked, round)));
          return store.byTrace(Kind.AUTHORIZATION, trace, round).orElseThrow();
        });
  }

  private UUID written(Partner partner, Asked asked, int round) {
    Instant now = clock.instant();
    try {
      return files
          .prepare(
              List.of(
                  asked.route() == Route.FHIR
                      ? new Outgoing(
                          partner,
                          "fhir-%s-%d.json".formatted(asked.request().trace(), round),
                          FhirAuthorization.write(asked.request(), round, now),
                          null,
                          now,
                          List.of())
                      : x12(partner, asked, now)))
          .getFirst();
    } catch (ContentException notWritable) {
      throw new NotAskable(Trouble.NOT_WRITABLE);
    }
  }

  private Outgoing x12(Partner partner, Asked asked, Instant now) {
    int number = partners.take(partner.id(), Counter.ISA, 1).at(0);
    return Outgoing.of(
        partner,
        SET,
        number,
        now,
        List.of(new Reading.Set(number, SET, ONLY_SET, VERSION, true, List.of())),
        out ->
            new AuthorizationFileWriter()
                .write(out, Inquiries.envelope(partner, number, now), asked.request()));
  }

  private void askOnce(Inquiry inquiry, Route route, int round) {
    if (Boolean.FALSE.equals(
        transaction.execute(status -> store.claim(inquiry.id(), Inquiries.LONGEST_CALL)))) {
      throw new PartnerAway("the request is being asked", null);
    }
    try {
      send(inquiry, route, round);
    } catch (PartnerAway | PartnerRefused silent) {
      int tries =
          transaction.execute(
              status -> store.unanswered(inquiry.id(), silent.getMessage(), Inquiries.MOST_TRIES));
      if (tries < Inquiries.MOST_TRIES) {
        throw silent;
      }
    } finally {
      transaction.executeWithoutResult(status -> store.release(inquiry.id()));
    }
  }

  private void send(Inquiry inquiry, Route route, int round) {
    Partner partner =
        transaction
            .execute(status -> partners.find(inquiry.partner()))
            .filter(one -> one.details().status() == Partner.Status.ACTIVE)
            .orElseThrow(() -> new NotAskable(Trouble.NO_PARTNER));
    String secret = transaction.execute(status -> partners.secret(partner.id())).orElseThrow();
    Exchange.Line line = Exchange.line(partner, secret);
    byte[] question =
        transaction.execute(status -> files.chunk(inquiry.request(), 0)).orElseThrow();
    byte[] answer =
        route == Route.FHIR
            ? exchange.askFhir(
                line, wasAnswered(inquiry) ? INQUIRE : SUBMIT, question, inquiry.isRepeated())
            : exchange.ask(line, question, inquiry.isRepeated());
    Read read =
        route == Route.FHIR
            ? fhir(inquiry.trace(), round, question, answer)
            : x12(partner, inquiry.trace(), answer);
    transaction.executeWithoutResult(status -> keep(inquiry, partner, answer, read));
  }

  private boolean wasAnswered(Inquiry inquiry) {
    return transaction
        .execute(status -> store.lastAnswered(Kind.AUTHORIZATION, inquiry.subject()))
        .isPresent();
  }

  private void keep(Inquiry inquiry, Partner partner, byte[] answer, Read read) {
    UUID stored =
        files.keepAnswer(
            FileId.at(clock.instant()),
            partner.id(),
            read.name(),
            answer,
            read.reading(),
            read.trouble().orElse(null));
    if (store.answered(inquiry.id(), stored)) {
      files.answered(inquiry.request());
      events.authorizations(
          List.of(new Answered(inquiry.subject(), inquiry.practice(), read.findings())));
    }
  }

  private static Read fhir(String trace, int round, byte[] question, byte[] answer) {
    return new Read(
        new Reading(List.of(), List.of(), List.of(), 0, false),
        Optional.empty(),
        "fhir-%s-%d-answer.json".formatted(trace, round),
        AuthorizationFindings.of(FhirAuthorization.read(answer, question, trace)));
  }

  private static Read x12(Partner partner, String trace, byte[] answer) {
    try {
      Reading reading = FileReading.of(new ByteArrayInputStream(answer));
      Optional<RawFile.Reason> trouble = reading.trouble(partner.details(), Set.of());
      return new Read(
          reading,
          trouble,
          Inquiries.nameOf(SET, reading),
          trouble.isPresent()
              ? AuthorizationFindings.failed(Trouble.UNCLEAR)
              : AuthorizationReading.toOurQuestion(new ByteArrayInputStream(answer), trace));
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
  }

  List<AuthorizationAnswer> in(RawFile file, Reading reading) {
    boolean has =
        reading.interchanges().stream()
            .flatMap(one -> one.sets().stream())
            .anyMatch(set -> set.type().equals(SET) && set.accepted());
    if (!has) {
      return List.of();
    }
    Set<String> known =
        AuthorizationReading.known(content(file), traces -> amongOurs(file.partnerId(), traces));
    return known.isEmpty()
        ? List.of()
        : AuthorizationReading.accepted(
            content(file), answer -> !Collections.disjoint(known, answer.traces()));
  }

  private Set<String> amongOurs(UUID partner, Set<String> traces) {
    return transaction
        .execute(status -> store.lastOfTraces(Kind.AUTHORIZATION, partner, traces))
        .stream()
        .map(Inquiry::trace)
        .collect(Collectors.toUnmodifiableSet());
  }

  void pushed(RawFile file, List<AuthorizationAnswer> answers) {
    Set<String> traces =
        answers.stream()
            .flatMap(answer -> answer.traces().stream())
            .collect(Collectors.toUnmodifiableSet());
    if (traces.isEmpty()) {
      return;
    }
    List<Inquiry> known = store.lastOfTraces(Kind.AUTHORIZATION, file.partnerId(), traces);
    if (known.isEmpty()) {
      return;
    }
    store.answeredByFile(known.stream().map(Inquiry::id).toList(), file.id());
    events.authorizations(
        known.stream()
            .map(
                one ->
                    new Answered(
                        one.subject(),
                        one.practice(),
                        AuthorizationReading.about(answers, one.trace())))
            .toList());
  }

  public List<String> texts(UUID authorization) {
    Inquiry inquiry =
        transaction
            .execute(status -> store.lastAnswered(Kind.AUTHORIZATION, authorization))
            .orElseThrow(Problems::notFound);
    RawFile answer = transaction.execute(status -> files.find(inquiry.response())).orElseThrow();
    byte[] question =
        transaction.execute(status -> files.chunk(inquiry.request(), 0)).orElseThrow();
    try (InputStream content = new BufferedInputStream(content(answer))) {
      content.mark(1);
      boolean isJson = content.read() == JSON_BEGINS;
      content.reset();
      return isJson
          ? AuthorizationFindings.of(
                  FhirAuthorization.read(content.readAllBytes(), question, inquiry.trace()))
              .texts()
          : AuthorizationReading.texts(content, inquiry.trace());
    } catch (IOException impossible) {
      throw new UncheckedIOException(impossible);
    }
  }

  private InputStream content(RawFile file) {
    return new StoredContent(files, transaction, file.id(), file.size(), file.sha256());
  }
}
