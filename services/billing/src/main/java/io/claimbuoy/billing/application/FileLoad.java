package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.web.Problems;
import io.micrometer.core.instrument.Timer;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "whoever loads a file records its begin and its end")
public class FileLoad {

  interface Target<R, S> {

    boolean begin(UUID load);

    void clear(UUID load);

    List<BadRow> store(UUID load, List<R> slice);

    default List<BadRow> overlaps() {
      return List.of();
    }

    S end(UUID load, boolean right, long rows, List<BadRow> bad);

    void abandon(UUID load);
  }

  private final Timer loads;
  private final TransactionTemplate transaction;

  public FileLoad(Timer loads, TransactionTemplate transaction) {
    this.loads = loads;
    this.transaction = transaction;
  }

  <R, S> S run(RowFile<R> file, Target<R, S> target) {
    UUID load = UUID.randomUUID();
    transaction.executeWithoutResult(
        status -> {
          if (!target.begin(load)) {
            throw Problems.refusal(
                HttpStatus.CONFLICT,
                "load-not-possible",
                "This list is loading right now or was loaded before.");
          }
        });
    Timer.Sample begun = Timer.start();
    try {
      transaction.executeWithoutResult(status -> target.clear(load));
      file.read(slice -> file.refuse(transaction.execute(status -> target.store(load, slice))));
      if (file.bad().isEmpty()) {
        file.refuse(transaction.execute(status -> target.overlaps()));
      }
      boolean right = file.bad().isEmpty();
      return transaction.execute(
          status -> {
            if (!right) {
              target.clear(load);
            }
            return target.end(load, right, file.rows(), file.bad());
          });
    } catch (RuntimeException | Error broken) {
      transaction.executeWithoutResult(status -> target.abandon(load));
      throw broken;
    } finally {
      begun.stop(loads);
    }
  }
}
