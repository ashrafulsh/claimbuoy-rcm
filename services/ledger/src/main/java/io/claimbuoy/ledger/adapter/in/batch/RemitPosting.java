package io.claimbuoy.ledger.adapter.in.batch;

import io.claimbuoy.ledger.application.PostingExceptions;
import io.claimbuoy.ledger.application.PostingStore.Payment;
import io.claimbuoy.ledger.application.PostingStore.State;
import io.claimbuoy.ledger.application.PostingStore.Waiting;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.ledger.application.Unposting;
import io.claimbuoy.platform.batch.BatchRuns;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.listener.SkipListener;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.item.ItemReader;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class RemitPosting {

  private static final Logger LOG = LoggerFactory.getLogger(RemitPosting.class);
  private static final String JOB = "postRemittance";
  private static final UUID FIRST = new UUID(0, 0);
  private static final int MOST_BROKEN = 100;

  private final Postings postings;
  private final PostingExceptions exceptions;
  private final Unposting unposting;
  private final BatchRuns runs;
  private final PlatformTransactionManager transactions;

  RemitPosting(
      Postings postings,
      PostingExceptions exceptions,
      Unposting unposting,
      JobOperator operator,
      JobRepository repository,
      PlatformTransactionManager transactions,
      Clock clock) {
    this.postings = postings;
    this.exceptions = exceptions;
    this.unposting = unposting;
    this.runs = new BatchRuns(operator, repository, clock);
    this.transactions = transactions;
  }

  public State post(UUID remittance) {
    Payment payment = postings.payment(remittance);
    if (payment.state() == State.UNPOSTING) {
      while (unposting.undoNext(remittance)) {
        LOG.debug("unposted {} claims of the remittance {}", Unposting.CHUNK, remittance);
      }
      return postings.payment(remittance).state();
    }
    if (payment.state() != State.POSTING) {
      return payment.state();
    }
    runs.once(JOB, "remittanceId", remittance, repository -> step(repository, payment));
    Optional<UUID> after = Optional.of(FIRST);
    while (after.isPresent()) {
      after = exceptions.correct(remittance, after.get());
    }
    State state = postings.finish(remittance);
    if (state == State.POSTED_WITH_DIFFERENCE) {
      LOG.error("the journal and the payment of the remittance {} differ", remittance);
    }
    return state;
  }

  private Step step(JobRepository repository, Payment payment) {
    return new StepBuilder("post", repository)
        .<Waiting, Waiting>chunk(Postings.CHUNK)
        .transactionManager(transactions)
        .reader(new Rows(payment.id()))
        .writer(rows -> postings.post(payment, List.copyOf(rows.getItems())))
        .faultTolerant()
        .skip(
            IllegalArgumentException.class,
            ArithmeticException.class,
            DataIntegrityViolationException.class)
        .skipLimit(MOST_BROKEN)
        .skipListener(
            new SkipListener<Waiting, Waiting>() {
              @Override
              public void onSkipInWrite(Waiting row, Throwable cause) {
                LOG.atWarn().setCause(cause).log("the posting {} needs a person", row.id());
                postings.park(payment, row);
              }
            })
        .build();
  }

  private final class Rows implements ItemReader<Waiting> {

    private final UUID remittance;
    private final Queue<Waiting> page = new ArrayDeque<>();
    private int after;

    private Rows(UUID remittance) {
      this.remittance = remittance;
    }

    @Override
    public Waiting read() {
      if (page.isEmpty()) {
        page.addAll(postings.waiting(remittance, after));
      }
      Waiting next = page.poll();
      after = next == null ? after : next.position();
      return next;
    }
  }
}
