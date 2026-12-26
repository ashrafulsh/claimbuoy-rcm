package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.Period;
import io.claimbuoy.ledger.adapter.in.web.generated.PeriodPage;
import io.claimbuoy.ledger.adapter.in.web.generated.PeriodsApi;
import io.claimbuoy.ledger.adapter.in.web.generated.ReopenReason;
import io.claimbuoy.ledger.application.PeriodStore.Kept;
import io.claimbuoy.ledger.application.Periods;
import io.claimbuoy.ledger.application.Periods.Shown;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Page;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PeriodController implements PeriodsApi {

  private final Periods periods;

  PeriodController(Periods periods) {
    this.periods = periods;
  }

  @Override
  public ResponseEntity<PeriodPage> listPeriods(UUID practiceId, Integer limit, String cursor) {
    Page<Shown> page = periods.page(practiceId, limit, cursor);
    return ResponseEntity.ok(
        new PeriodPage(page.items().stream().map(PeriodController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Period> closePeriod(UUID id, String ifMatch) {
    return answer(periods.close(id, ifMatch));
  }

  @Override
  public ResponseEntity<Period> reopenPeriod(UUID id, ReopenReason why, String ifMatch) {
    return answer(periods.reopen(id, ifMatch, why.getReason()));
  }

  private static ResponseEntity<Period> answer(Shown changed) {
    return ResponseEntity.ok().eTag(EntityTags.of(changed.period().version())).body(shown(changed));
  }

  private static Period shown(Shown shown) {
    Kept period = shown.period();
    return new Period(
            period.id(),
            period.version(),
            period.month(),
            period.isClosed() ? Period.StateEnum.CLOSED : Period.StateEnum.OPEN,
            shown.mayClose())
        .closedAt(period.closedAt())
        .reopenReason(period.reopenReason());
  }
}
