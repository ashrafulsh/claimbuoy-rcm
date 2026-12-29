package io.claimbuoy.ledger.application;

import io.claimbuoy.ledger.application.JournalReads.Place;
import io.claimbuoy.ledger.application.PostingReads.ClaimBlock;
import io.claimbuoy.ledger.application.PostingReads.Shown;
import io.claimbuoy.ledger.domain.posting.BusinessDays;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.transaction.annotation.Transactional;

public class PostingViews {

  private static final int MOST_BLOCKS = 100;

  private final PostingReads reads;
  private final PracticeDays practices;
  private final Audit audit;
  private final Clock clock;

  public PostingViews(PostingReads reads, PracticeDays practices, Audit audit, Clock clock) {
    this.reads = reads;
    this.practices = practices;
    this.audit = audit;
    this.clock = clock;
  }

  @Audited(AuditAction.POSTING_VIEWED)
  @Transactional(readOnly = true)
  public List<ClaimBlock> ofClaim(UUID practice, UUID claim) {
    audit.note(AuditSubject.CLAIM, claim, practice);
    return reads.ofClaim(practice, claim, MOST_BLOCKS);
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
