package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.BadRow;
import io.claimbuoy.billing.adapter.in.web.generated.Contract;
import io.claimbuoy.billing.adapter.in.web.generated.ContractContent;
import io.claimbuoy.billing.adapter.in.web.generated.ContractEnd;
import io.claimbuoy.billing.adapter.in.web.generated.ContractHead;
import io.claimbuoy.billing.adapter.in.web.generated.ContractPage;
import io.claimbuoy.billing.adapter.in.web.generated.ContractStatus;
import io.claimbuoy.billing.adapter.in.web.generated.ContractTerm;
import io.claimbuoy.billing.adapter.in.web.generated.ContractsApi;
import io.claimbuoy.billing.adapter.in.web.generated.FeeSchedule;
import io.claimbuoy.billing.adapter.in.web.generated.FeeSchedulePage;
import io.claimbuoy.billing.adapter.in.web.generated.FeeScheduleStatus;
import io.claimbuoy.billing.adapter.in.web.generated.NewContract;
import io.claimbuoy.billing.adapter.in.web.generated.NewFeeSchedule;
import io.claimbuoy.billing.adapter.in.web.generated.NoPriceReason;
import io.claimbuoy.billing.adapter.in.web.generated.PriceMethod;
import io.claimbuoy.billing.adapter.in.web.generated.PriceQuestion;
import io.claimbuoy.billing.adapter.in.web.generated.PriceQuote;
import io.claimbuoy.billing.adapter.in.web.generated.PriceStep;
import io.claimbuoy.billing.adapter.in.web.generated.PriceStepKind;
import io.claimbuoy.billing.adapter.in.web.generated.PricedLine;
import io.claimbuoy.billing.adapter.in.web.generated.QuestionLine;
import io.claimbuoy.billing.application.Contracts;
import io.claimbuoy.billing.application.Contracts.Wanted;
import io.claimbuoy.billing.application.Contracts.WantedTerm;
import io.claimbuoy.billing.application.Contracts.Way;
import io.claimbuoy.billing.application.FeeSchedules;
import io.claimbuoy.billing.application.Prices;
import io.claimbuoy.billing.application.Prices.Quote;
import io.claimbuoy.billing.application.Prices.WantedLine;
import io.claimbuoy.billing.domain.Contract.Head;
import io.claimbuoy.billing.domain.pricing.Method;
import io.claimbuoy.billing.domain.pricing.Term;
import io.claimbuoy.platform.files.SentFile;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Page;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ContractController implements ContractsApi {

  private final Contracts contracts;
  private final FeeSchedules schedules;
  private final Prices prices;

  ContractController(Contracts contracts, FeeSchedules schedules, Prices prices) {
    this.contracts = contracts;
    this.schedules = schedules;
    this.prices = prices;
  }

  @Override
  public ResponseEntity<ContractPage> listContracts(
      Integer limit, String cursor, UUID practiceId, UUID payerId) {
    Page<Head> page = contracts.page(practiceId, payerId, cursor, limit);
    return ResponseEntity.ok(
        new ContractPage(page.items().stream().map(ContractController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Contract> addContract(String idempotencyKey, NewContract wanted) {
    return answer(
        HttpStatus.CREATED,
        contracts.add(
            wanted.getPracticeId(),
            wanted.getPayerId(),
            new Wanted(
                wanted.getName(),
                wanted.getFirstDay(),
                wanted.getLastDay(),
                wanted.getReductions(),
                terms(wanted.getTerms()))));
  }

  @Override
  public ResponseEntity<Contract> getContract(UUID id) {
    return answer(HttpStatus.OK, contracts.get(id));
  }

  @Override
  public ResponseEntity<Contract> changeContract(UUID id, ContractContent wanted, String ifMatch) {
    return answer(
        HttpStatus.OK,
        contracts.change(
            id,
            ifMatch,
            new Wanted(
                wanted.getName(),
                wanted.getFirstDay(),
                wanted.getLastDay(),
                wanted.getReductions(),
                terms(wanted.getTerms()))));
  }

  @Override
  public ResponseEntity<Contract> activateContract(UUID id, String idempotencyKey, String ifMatch) {
    return answer(HttpStatus.OK, contracts.activate(id, ifMatch));
  }

  @Override
  public ResponseEntity<Contract> endContract(
      UUID id, String idempotencyKey, ContractEnd wanted, String ifMatch) {
    return answer(HttpStatus.OK, contracts.end(id, ifMatch, wanted.getLastDay()));
  }

  @Override
  public ResponseEntity<FeeSchedulePage> listFeeSchedules(
      Integer limit, String cursor, UUID payerId) {
    Page<io.claimbuoy.billing.domain.FeeSchedule> page = schedules.page(payerId, cursor, limit);
    return ResponseEntity.ok(
        new FeeSchedulePage(page.items().stream().map(ContractController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<FeeSchedule> addFeeSchedule(String idempotencyKey, NewFeeSchedule wanted) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            shown(
                schedules.add(
                    wanted.getPayerId(),
                    wanted.getPracticeId(),
                    wanted.getName(),
                    wanted.getVersion(),
                    wanted.getFirstDay(),
                    wanted.getLastDay())));
  }

  @Override
  public ResponseEntity<FeeSchedule> getFeeSchedule(UUID id) {
    return ResponseEntity.ok(shown(schedules.get(id)));
  }

  @Override
  public ResponseEntity<FeeSchedule> loadFeeSchedule(UUID id, InputStreamResource body) {
    io.claimbuoy.billing.domain.FeeSchedule loaded =
        SentFile.read(body, content -> schedules.load(id, content));
    return ResponseEntity.ok(shown(loaded));
  }

  @Override
  public ResponseEntity<PriceQuote> quotePrices(PriceQuestion wanted) {
    List<QuestionLine> lines = wanted.getLines();
    Quote quote =
        prices.quote(
            wanted.getPracticeId(),
            wanted.getPayerId(),
            wanted.getServiceDate(),
            lines == null ? null : lines.stream().map(ContractController::line).toList());
    return ResponseEntity.ok(
        new PriceQuote(quote.lines().stream().map(ContractController::shown).toList())
            .contractId(quote.contract()));
  }

  private static WantedLine line(QuestionLine line) {
    return line == null
        ? null
        : new WantedLine(
            line.getCode(),
            line.getModifiers() == null ? List.of() : line.getModifiers(),
            line.getPlaceOfService(),
            line.getUnits(),
            line.getChargeCents());
  }

  private static List<WantedTerm> terms(List<ContractTerm> terms) {
    return terms == null ? null : terms.stream().map(ContractController::term).toList();
  }

  private static WantedTerm term(ContractTerm term) {
    return term == null
        ? null
        : new WantedTerm(
            term.getPriority(),
            term.getCodes(),
            term.getMethod() == null ? null : Way.valueOf(term.getMethod().name()),
            term.getFeeScheduleId(),
            term.getPercent(),
            term.getFlatCents(),
            Boolean.TRUE.equals(term.getLesserOfCharge()),
            term.getMultipleProcedureGroup());
  }

  private static ResponseEntity<Contract> answer(
      HttpStatus status, io.claimbuoy.billing.domain.Contract contract) {
    Map<String, String> names = new TreeMap<>();
    contract.scheduleNames().forEach((id, name) -> names.put(id.toString(), name));
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(contract.head().revision()))
        .body(
            new Contract(
                shown(contract.head()),
                contract.terms().reductions().stream().map(BigDecimal::toPlainString).toList(),
                contract.terms().terms().stream().map(ContractController::shown).toList(),
                names));
  }

  private static ContractHead shown(Head head) {
    return new ContractHead(
            head.id(),
            head.practiceId(),
            head.practiceCode(),
            head.payerId(),
            head.payerName(),
            head.name(),
            head.version(),
            head.effective().first(),
            ContractStatus.valueOf(head.status().name()),
            head.revision())
        .lastDay(head.effective().last());
  }

  private static ContractTerm shown(Term term) {
    ContractTerm shown =
        new ContractTerm(
                term.priority(), term.codes().masks(), way(term.method()), term.lesserOfCharge())
            .multipleProcedureGroup(term.reducedTogether());
    return switch (term.method()) {
      case Method.FeeSchedule(var schedule, var percent) ->
          shown.feeScheduleId(schedule).percent(percent.toPlainString());
      case Method.PercentOfCharge(var percent) -> shown.percent(percent.toPlainString());
      case Method.Flat(var cents) -> shown.flatCents(cents);
    };
  }

  private static PriceMethod way(Method method) {
    return switch (method) {
      case Method.FeeSchedule fees -> PriceMethod.FEE_SCHEDULE;
      case Method.PercentOfCharge percent -> PriceMethod.PERCENT_OF_CHARGE;
      case Method.Flat flat -> PriceMethod.FLAT;
    };
  }

  private static FeeSchedule shown(io.claimbuoy.billing.domain.FeeSchedule schedule) {
    return new FeeSchedule(
            schedule.id(),
            schedule.name(),
            schedule.version(),
            schedule.effective().first(),
            FeeScheduleStatus.valueOf(schedule.status().name()),
            schedule.rows(),
            schedule.badRows().stream()
                .map(row -> new BadRow(row.detail()).line(row.line()))
                .toList())
        .payerId(schedule.payerId())
        .payerName(schedule.payerName())
        .practiceId(schedule.practiceId())
        .practiceName(schedule.practiceName())
        .lastDay(schedule.effective().last());
  }

  static PricedLine shown(io.claimbuoy.billing.domain.pricing.PricedLine line) {
    return new PricedLine(
            line.steps().stream()
                .map(
                    step ->
                        new PriceStep(PriceStepKind.valueOf(step.kind().name()), step.inputs())
                            .result(step.result()))
                .toList())
        .expectedCents(line.expectedCents())
        .reason(line.reason() == null ? null : NoPriceReason.valueOf(line.reason().name()));
  }
}
