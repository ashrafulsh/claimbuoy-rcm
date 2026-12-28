package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.BadRow;
import io.claimbuoy.ledger.adapter.in.web.generated.Deposit;
import io.claimbuoy.ledger.adapter.in.web.generated.DepositCandidates;
import io.claimbuoy.ledger.adapter.in.web.generated.DepositMatch;
import io.claimbuoy.ledger.adapter.in.web.generated.DepositPage;
import io.claimbuoy.ledger.adapter.in.web.generated.DepositPosting;
import io.claimbuoy.ledger.adapter.in.web.generated.DepositProblem;
import io.claimbuoy.ledger.adapter.in.web.generated.DepositState;
import io.claimbuoy.ledger.adapter.in.web.generated.DepositsApi;
import io.claimbuoy.ledger.adapter.in.web.generated.DepositsLoaded;
import io.claimbuoy.ledger.adapter.in.web.generated.NewDeposit;
import io.claimbuoy.ledger.adapter.in.web.generated.UnmatchReason;
import io.claimbuoy.ledger.application.DepositStore.Fresh;
import io.claimbuoy.ledger.application.DepositStore.Kept;
import io.claimbuoy.ledger.application.DepositStore.Paid;
import io.claimbuoy.ledger.application.DepositStore.State;
import io.claimbuoy.ledger.application.Deposits;
import io.claimbuoy.ledger.application.Deposits.Loaded;
import io.claimbuoy.platform.files.SentFile;
import io.claimbuoy.platform.web.Page;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class DepositController implements DepositsApi {

  private final Deposits deposits;

  DepositController(Deposits deposits) {
    this.deposits = deposits;
  }

  @Override
  public ResponseEntity<DepositPage> listDeposits(
      UUID practiceId, DepositState state, Integer limit, String cursor) {
    Page<Kept> page =
        deposits.page(
            practiceId, state == null ? null : State.valueOf(state.name()), limit, cursor);
    return ResponseEntity.ok(
        new DepositPage(page.items().stream().map(DepositController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<DepositCandidates> listDepositCandidates(UUID id) {
    return ResponseEntity.ok(
        new DepositCandidates(
            deposits.candidates(id).stream().map(PostingController::shown).toList()));
  }

  @Override
  public ResponseEntity<Deposit> addDeposit(NewDeposit wanted) {
    Long cents = wanted.getCents();
    Kept added =
        deposits.add(
            wanted.getPracticeId(),
            new Fresh(wanted.getDepositDate(), cents == null ? 0 : cents, wanted.getReference()));
    return ResponseEntity.status(HttpStatus.CREATED).body(shown(added));
  }

  @Override
  public ResponseEntity<DepositsLoaded> loadDeposits(UUID practiceId, InputStreamResource body) {
    Loaded loaded = SentFile.read(body, content -> deposits.load(practiceId, content));
    return ResponseEntity.ok(
        new DepositsLoaded(
            loaded.rows(),
            loaded.added(),
            loaded.rows() - loaded.added(),
            loaded.matched(),
            loaded.bad().stream().map(row -> new BadRow(row.detail()).line(row.line())).toList()));
  }

  @Override
  public ResponseEntity<Deposit> matchDeposit(UUID id, DepositMatch wanted) {
    return ResponseEntity.ok(shown(deposits.match(id, wanted.getRemittanceId())));
  }

  @Override
  public ResponseEntity<Deposit> unmatchDeposit(UUID id, UnmatchReason why) {
    return ResponseEntity.ok(shown(deposits.unmatch(id, why.getReason())));
  }

  private static Deposit shown(Kept one) {
    Paid paid = one.paid();
    return new Deposit(
            one.id(),
            one.practice(),
            one.day(),
            one.cents(),
            one.reference(),
            DepositState.valueOf(one.state().name()))
        .problem(one.problem() == null ? null : DepositProblem.valueOf(one.problem().name()))
        .posting(
            paid == null
                ? null
                : new DepositPosting(paid.remittance(), paid.trace(), paid.day())
                    .payerName(paid.payerName()));
  }
}
