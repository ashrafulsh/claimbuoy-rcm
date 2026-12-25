package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.AskedPerson;
import io.claimbuoy.billing.adapter.in.web.generated.NewPriorAuth;
import io.claimbuoy.billing.adapter.in.web.generated.NewPriorAuthLine;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuth;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthAnswer;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthDecision;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthDetail;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthGiven;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthHead;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthLine;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthNeed;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthPage;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthPerformer;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthQuestion;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthSentBy;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthState;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthTab;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthTrouble;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthUrgency;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthWords;
import io.claimbuoy.billing.adapter.in.web.generated.PriorAuthsApi;
import io.claimbuoy.billing.adapter.in.web.generated.SexCode;
import io.claimbuoy.billing.application.PriorAuthStore.Filter;
import io.claimbuoy.billing.application.PriorAuthStore.Said;
import io.claimbuoy.billing.application.PriorAuthStore.Shown;
import io.claimbuoy.billing.application.PriorAuthStore.Tab;
import io.claimbuoy.billing.application.PriorAuths;
import io.claimbuoy.billing.domain.AuthNeed;
import io.claimbuoy.billing.domain.Coverage;
import io.claimbuoy.billing.domain.PriorAuth.Line;
import io.claimbuoy.billing.domain.PriorAuth.State;
import io.claimbuoy.billing.domain.PriorAuth.Urgency;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Page;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PriorAuthController implements PriorAuthsApi {

  private final PriorAuths authorizations;
  private final Clock clock;

  PriorAuthController(PriorAuths authorizations, Clock clock) {
    this.authorizations = authorizations;
    this.clock = clock;
  }

  @Override
  public ResponseEntity<PriorAuthPage> listPriorAuths(
      UUID practiceId, UUID patientId, PriorAuthTab tab, Integer limit, String cursor) {
    Page<Shown> page =
        authorizations.page(
            new Filter(tab == null ? Tab.ALL : Tab.valueOf(tab.name()), practiceId, patientId),
            limit,
            cursor);
    Instant now = clock.instant();
    return ResponseEntity.ok(
        new PriorAuthPage(page.items().stream().map(one -> shown(one, now)).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<PriorAuthHead> addPriorAuth(String idempotencyKey, NewPriorAuth wanted) {
    return head(
        HttpStatus.CREATED,
        authorizations.add(
            new PriorAuths.Request(
                wanted.getCoverageId(),
                wanted.getProviderId(),
                wanted.getUrgency() == null ? null : Urgency.valueOf(wanted.getUrgency().name()),
                wanted.getLines() == null
                    ? null
                    : wanted.getLines().stream()
                        .map(
                            line ->
                                line == null
                                    ? new PriorAuths.WantedLine(null, null, null, null)
                                    : new PriorAuths.WantedLine(
                                        line.getCode(),
                                        line.getUnits(),
                                        line.getFirstDay(),
                                        line.getLastDay()))
                        .toList())));
  }

  @Override
  public ResponseEntity<PriorAuthNeed> getPriorAuthNeed(
      UUID coverageId, String code, LocalDate on, Integer units) {
    AuthNeed need = authorizations.need(coverageId, code, on, units);
    return ResponseEntity.ok(
        new PriorAuthNeed(PriorAuthNeed.ResultEnum.valueOf(need.result().name()))
            .priorAuthId(need.authorization())
            .unitsLeft(need.unitsLeft()));
  }

  @Override
  public ResponseEntity<PriorAuthDetail> getPriorAuth(UUID id) {
    PriorAuths.Detail detail = authorizations.view(id);
    return ResponseEntity.ok()
        .eTag(EntityTags.of(detail.shown().auth().version()))
        .body(
            new PriorAuthDetail(
                shown(detail.shown(), clock.instant()),
                detail.answers().stream().map(PriorAuthController::shown).toList()));
  }

  @Override
  public ResponseEntity<PriorAuthWords> getPriorAuthWords(UUID id) {
    return ResponseEntity.ok(new PriorAuthWords(authorizations.texts(id)));
  }

  @Override
  public ResponseEntity<PriorAuthHead> sendPriorAuth(UUID id) {
    return head(HttpStatus.ACCEPTED, authorizations.send(id));
  }

  @Override
  public ResponseEntity<PriorAuthHead> recordPriorAuth(
      UUID id, PriorAuthDecision said, String ifMatch) {
    return head(
        HttpStatus.OK,
        authorizations.record(
            id,
            ifMatch,
            new PriorAuths.Decision(
                said.getState() == null ? null : State.valueOf(said.getState().name()),
                said.getNumber(),
                said.getReasonCode(),
                said.getLines() == null
                    ? List.of()
                    : said.getLines().stream().map(PriorAuthController::given).toList())));
  }

  @Override
  public ResponseEntity<PriorAuthHead> cancelPriorAuth(UUID id, String ifMatch) {
    return head(HttpStatus.OK, authorizations.cancel(id, ifMatch));
  }

  @Override
  public ResponseEntity<PriorAuthQuestion> getPriorAuthQuestion(UUID id, UUID tenant) {
    PriorAuths.Question question = authorizations.question(id);
    io.claimbuoy.billing.domain.PriorAuth auth = question.auth();
    return ResponseEntity.ok(
        new PriorAuthQuestion(
                auth.id(),
                auth.practiceId(),
                auth.trace(),
                PriorAuthSentBy.valueOf(auth.route().name()),
                auth.urgency() == Urgency.URGENT,
                question.payer().id(),
                question.payer().name(),
                question.payer().electronicId(),
                question.practice().name(),
                question.practice().npi(),
                new PriorAuthPerformer(
                    question.provider().firstName(),
                    question.provider().lastName(),
                    question.provider().npi()),
                question.coverage().terms().memberId(),
                asked(question.coverage().holder(question.patient())),
                auth.lines().stream()
                    .map(
                        line ->
                            new NewPriorAuthLine(
                                line.asked().code(),
                                line.asked().units(),
                                line.asked().days().first(),
                                line.asked().days().last()))
                    .toList())
            .patient(asked(question.coverage().dependent(question.patient()))));
  }

  private static PriorAuths.GivenLine given(PriorAuthGiven line) {
    return line == null
        ? new PriorAuths.GivenLine(null, null, null, null)
        : new PriorAuths.GivenLine(
            line.getCode(), line.getUnits(), line.getFirstDay(), line.getLastDay());
  }

  private static ResponseEntity<PriorAuthHead> head(
      HttpStatus status, io.claimbuoy.billing.domain.PriorAuth auth) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(auth.version()))
        .body(
            new PriorAuthHead(
                auth.id(), auth.version(), PriorAuthState.valueOf(auth.state().name())));
  }

  private static AskedPerson asked(Coverage.Subscriber person) {
    return person == null
        ? null
        : new AskedPerson(
            person.name().first(),
            person.name().last(),
            person.birthDate(),
            SexCode.valueOf(person.sex().name()));
  }

  private static PriorAuth shown(Shown one, Instant now) {
    io.claimbuoy.billing.domain.PriorAuth auth = one.auth();
    return new PriorAuth(
            auth.id(),
            auth.version(),
            auth.practiceId(),
            auth.patientId(),
            one.patientNumber(),
            one.patient().first(),
            one.patient().last(),
            auth.coverageId(),
            one.payerName(),
            auth.providerId(),
            one.provider().first() + " " + one.provider().last(),
            PriorAuthUrgency.valueOf(auth.urgency().name()),
            PriorAuthSentBy.valueOf(auth.route().name()),
            PriorAuthState.valueOf(auth.state().name()),
            auth.createdAt(),
            auth.isLate(now),
            auth.round(),
            auth.texts(),
            auth.lines().stream().map(PriorAuthController::shown).toList())
        .sentAt(auth.sentAt())
        .dueAt(auth.dueAt())
        .number(auth.number())
        .reasonCode(auth.reasonCode())
        .trouble(trouble(auth.trouble()))
        .endsOn(one.ends());
  }

  private static PriorAuthLine shown(Line line) {
    PriorAuthLine shown =
        new PriorAuthLine(
                line.asked().code(),
                line.asked().units(),
                line.asked().days().first(),
                line.asked().days().last(),
                line.usedUnits())
            .approvedUnits(line.approvedUnits());
    return line.valid() == null
        ? shown
        : shown.validFrom(line.valid().first()).validTo(line.valid().last());
  }

  private static PriorAuthAnswer shown(Said said) {
    return new PriorAuthAnswer(
            said.at(),
            PriorAuthState.valueOf(said.state().name()),
            said.byAPerson(),
            said.counted())
        .number(said.number())
        .reasonCode(said.reasonCode())
        .trouble(trouble(said.trouble()));
  }

  private static PriorAuthTrouble trouble(io.claimbuoy.billing.domain.PriorAuth.Trouble trouble) {
    return trouble == null ? null : PriorAuthTrouble.valueOf(trouble.name());
  }
}
