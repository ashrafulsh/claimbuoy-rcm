package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalReads.Place;
import io.claimbuoy.ledger.application.PostingReads.Shown;
import io.claimbuoy.ledger.domain.posting.BusinessDays;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

public class PostingViews {

  private final PostingReads reads;
  private final PracticeDays practices;
  private final Clock clock;

  public PostingViews(PostingReads reads, PracticeDays practices, Clock clock) {
    this.reads = reads;
    this.practices = practices;
    this.clock = clock;
  }

  @Transactional(readOnly = true)
  public Shown view(UUID remittance) {
    return reads.find(remittance).orElseThrow(Problems::notFound);
  }

  @Transactional(readOnly = true)
  public Page<Shown> page(UUID practice, boolean isLate, Integer limit, String cursor) {
    int size = Page.size(limit);
    LocalDate until =
        isLate
            ? practices
                .today(practice, clock.instant())
                .map(BusinessDays::lastLate)
                .orElse(LocalDate.EPOCH)
            : null;
    List<Shown> found = reads.page(practice, until, Place.of(cursor), size + 1);
    return Page.of(found, size, one -> one.day() + " " + one.remittance());
  }

  @Transactional(readOnly = true)
  public long late() {
    return reads.late(BusinessDays.lastLate(LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)));
  }
}
