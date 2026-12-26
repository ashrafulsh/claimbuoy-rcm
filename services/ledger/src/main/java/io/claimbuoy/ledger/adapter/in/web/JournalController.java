package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.Balance;
import io.claimbuoy.ledger.adapter.in.web.generated.BalancePage;
import io.claimbuoy.ledger.adapter.in.web.generated.Entry;
import io.claimbuoy.ledger.adapter.in.web.generated.EntryKind;
import io.claimbuoy.ledger.adapter.in.web.generated.EntryLine;
import io.claimbuoy.ledger.adapter.in.web.generated.EntryPage;
import io.claimbuoy.ledger.adapter.in.web.generated.EntryRow;
import io.claimbuoy.ledger.adapter.in.web.generated.JournalApi;
import io.claimbuoy.ledger.adapter.in.web.generated.LedgerAccount;
import io.claimbuoy.ledger.application.JournalReads.Full;
import io.claimbuoy.ledger.application.JournalReads.Head;
import io.claimbuoy.ledger.application.JournalReads.NamedLine;
import io.claimbuoy.ledger.application.JournalReads.Wanted;
import io.claimbuoy.ledger.application.JournalViews;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.platform.web.Page;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class JournalController implements JournalApi {

  private final JournalViews journal;

  JournalController(JournalViews journal) {
    this.journal = journal;
  }

  @Override
  public ResponseEntity<EntryPage> listEntries(
      UUID practiceId,
      UUID encounterId,
      UUID claimId,
      LedgerAccount account,
      LocalDate from,
      LocalDate to,
      Integer limit,
      String cursor) {
    Page<Head> page =
        journal.page(
            new Wanted(practiceId, encounterId, claimId, known(account), from, to), limit, cursor);
    return ResponseEntity.ok(
        new EntryPage(page.items().stream().map(JournalController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Entry> getEntry(UUID id) {
    Full full = journal.entry(id);
    Head head = full.head();
    return ResponseEntity.ok(
        new Entry(
                head.id(),
                EntryKind.valueOf(head.kind().name()),
                head.day(),
                head.postedAt(),
                head.practice(),
                full.lines().stream().map(JournalController::shown).toList())
            .originalDate(head.askedDay())
            .encounterId(
                full.lines().stream()
                    .map(line -> line.line().about().encounter())
                    .filter(Objects::nonNull)
                    .findFirst()
                    .orElse(null))
            .reversesEntryId(full.reverses())
            .reversedByEntryId(full.reversedBy())
            .reason(full.reason()));
  }

  @Override
  public ResponseEntity<BalancePage> listBalances(
      UUID practiceId, LedgerAccount account, UUID encounterId, Integer limit, String cursor) {
    Page<io.claimbuoy.ledger.application.JournalReads.Balance> page =
        journal.balances(practiceId, known(account), encounterId, limit, cursor);
    return ResponseEntity.ok(
        new BalancePage(page.items().stream().map(JournalController::shown).toList())
            .next(page.next()));
  }

  private static Account known(LedgerAccount account) {
    return account == null ? null : Account.valueOf(account.name());
  }

  private static EntryRow shown(Head head) {
    return new EntryRow(
            head.id(),
            EntryKind.valueOf(head.kind().name()),
            head.day(),
            head.postedAt(),
            head.debitCents(),
            head.receivableCents())
        .originalDate(head.askedDay());
  }

  private static EntryLine shown(NamedLine named) {
    Account account = named.line().account();
    return new EntryLine(
            LedgerAccount.valueOf(account.name()), account.code(), named.line().cents())
        .chargeLineId(named.line().about().chargeLine())
        .encounterId(named.line().about().encounter())
        .payerName(named.payerName())
        .serviceDate(named.line().about().serviceDate());
  }

  private static Balance shown(io.claimbuoy.ledger.application.JournalReads.Balance balance) {
    return new Balance(LedgerAccount.valueOf(balance.account().name()), balance.cents())
        .chargeLineId(balance.chargeLine())
        .payerId(balance.payer())
        .payerName(balance.payerName())
        .patientAccountId(balance.patientAccount())
        .serviceDate(balance.serviceDate());
  }
}
