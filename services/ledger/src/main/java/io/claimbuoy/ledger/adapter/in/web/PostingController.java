package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.Posting;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingPage;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingState;
import io.claimbuoy.ledger.adapter.in.web.generated.PostingsApi;
import io.claimbuoy.ledger.application.PostingReads.Shown;
import io.claimbuoy.ledger.application.PostingViews;
import io.claimbuoy.platform.web.Page;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PostingController implements PostingsApi {

  private final PostingViews postings;

  PostingController(PostingViews postings) {
    this.postings = postings;
  }

  @Override
  public ResponseEntity<PostingPage> listPostings(
      UUID practiceId, Boolean late, Integer limit, String cursor) {
    Page<Shown> page = postings.page(practiceId, Boolean.TRUE.equals(late), limit, cursor);
    return ResponseEntity.ok(
        new PostingPage(page.items().stream().map(PostingController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Posting> getPosting(UUID id) {
    return ResponseEntity.ok(shown(postings.view(id)));
  }

  static Posting shown(Shown one) {
    return new Posting(
            one.remittance(),
            one.practice(),
            one.trace(),
            one.day(),
            one.totalCents(),
            one.claimCount(),
            one.staged(),
            one.posted(),
            one.parked(),
            PostingState.valueOf(one.state().name()))
        .payerName(one.payerName())
        .depositDate(one.depositDay());
  }
}
