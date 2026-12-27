package io.claimbuoy.edi.adapter.in.batch;

import io.claimbuoy.edi.application.RemitIntake;
import io.claimbuoy.edi.application.RemitItem;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobExecutionException;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;

@Component
public class RemitReading {

  static final String JOB = "readRemittance";

  private static final Duration SILENCE = Duration.ofMinutes(2);

  private final RemitIntake intake;
  private final JobOperator operator;
  private final JobRepository runs;
  private final PlatformTransactionManager transactions;
  private final Clock clock;

  RemitReading(
      RemitIntake intake,
      JobOperator operator,
      JobRepository runs,
      PlatformTransactionManager transactions,
      Clock clock) {
    this.intake = intake;
    this.operator = operator;
    this.runs = runs;
    this.transactions = transactions;
    this.clock = clock;
  }

  public void read(UUID file) {
    JobParameters parameters =
        new JobParametersBuilder()
            .addString("tenantId", TenantContext.require().tenant().toString())
            .addString("rawFileId", file.toString())
            .toJobParameters();
    JobExecution last = runs.getLastJobExecution(JOB, parameters);
    if (last != null && last.getStatus() == BatchStatus.COMPLETED) {
      return;
    }
    if (last != null && (last.isRunning() || last.getStatus() == BatchStatus.UNKNOWN)) {
      giveUp(last);
    }
    JobExecution done;
    try {
      done = operator.start(job(file), parameters);
    } catch (JobExecutionException refused) {
      throw new IllegalStateException("the file cannot be read now: " + file, refused);
    }
    if (done.getStatus() != BatchStatus.COMPLETED) {
      throw broken(file, done.getAllFailureExceptions());
    }
  }

  private void giveUp(JobExecution last) {
    LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneId.systemDefault());
    LocalDateTime sign =
        Stream.concat(
                Stream.of(last.getCreateTime(), last.getLastUpdated()),
                last.getStepExecutions().stream().map(StepExecution::getLastUpdated))
            .filter(Objects::nonNull)
            .max(LocalDateTime::compareTo)
            .orElseThrow();
    if (last.isRunning() && sign.isAfter(now.minus(SILENCE))) {
      throw new IllegalStateException("another worker reads the file of run " + last.getId());
    }
    last.getStepExecutions().stream()
        .filter(step -> step.getStatus() != BatchStatus.COMPLETED)
        .findFirst()
        .ifPresent(step -> fail(step, now));
    last.setStatus(BatchStatus.FAILED);
    last.setEndTime(now);
    runs.update(last);
  }

  private void fail(StepExecution step, LocalDateTime now) {
    step.setStatus(BatchStatus.FAILED);
    step.setEndTime(now);
    runs.update(step);
  }

  private Job job(UUID file) {
    RemitReader reader = new RemitReader(() -> intake.open(file));
    return new JobBuilder(JOB, runs)
        .start(
            new StepBuilder("read", runs)
                .<RemitItem, RemitItem>chunk(RemitIntake.CHUNK)
                .transactionManager(transactions)
                .reader(reader)
                .writer(items -> intake.keep(file, List.copyOf(items.getItems())))
                .build())
        .build();
  }

  private static RuntimeException broken(UUID file, List<Throwable> failures) {
    return !failures.isEmpty() && failures.getFirst() instanceof RuntimeException first
        ? first
        : new IllegalStateException(
            "the file was not read to its end: " + file,
            failures.isEmpty() ? null : failures.getFirst());
  }
}
