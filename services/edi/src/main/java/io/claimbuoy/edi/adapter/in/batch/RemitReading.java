package io.claimbuoy.edi.adapter.in.batch;

import io.claimbuoy.edi.application.RemitIntake;
import io.claimbuoy.edi.application.RemitItem;
import io.claimbuoy.platform.batch.BatchRuns;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class RemitReading {

  static final String JOB = "readRemittance";

  private final RemitIntake intake;
  private final BatchRuns runs;
  private final PlatformTransactionManager transactions;

  RemitReading(
      RemitIntake intake,
      JobOperator operator,
      JobRepository repository,
      PlatformTransactionManager transactions,
      Clock clock) {
    this.intake = intake;
    this.runs = new BatchRuns(operator, repository, clock);
    this.transactions = transactions;
  }

  public void read(UUID file) {
    runs.once(JOB, "rawFileId", file, repository -> step(repository, file));
  }

  private Step step(JobRepository repository, UUID file) {
    RemitReader reader = new RemitReader(() -> intake.open(file));
    return new StepBuilder("read", repository)
        .<RemitItem, RemitItem>chunk(RemitIntake.CHUNK)
        .transactionManager(transactions)
        .reader(reader)
        .writer(items -> intake.keep(file, List.copyOf(items.getItems())))
        .build();
  }
}
