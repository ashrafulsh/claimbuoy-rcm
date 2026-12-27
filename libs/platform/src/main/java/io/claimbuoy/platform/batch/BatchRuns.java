package io.claimbuoy.platform.batch;

import io.claimbuoy.platform.tenancy.TenantContext;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobExecutionException;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.StepExecution;

public final class BatchRuns {

  private static final Duration SILENCE = Duration.ofMinutes(2);

  private final JobOperator operator;
  private final JobRepository runs;
  private final Clock clock;

  public BatchRuns(JobOperator operator, JobRepository runs, Clock clock) {
    this.operator = operator;
    this.runs = runs;
    this.clock = clock;
  }

  public void once(String name, String subject, UUID id, Function<JobRepository, Step> work) {
    JobParameters parameters =
        new JobParametersBuilder()
            .addString("tenantId", TenantContext.require().tenant().toString())
            .addString(subject, id.toString())
            .toJobParameters();
    JobExecution last = runs.getLastJobExecution(name, parameters);
    if (last != null && last.getStatus() == BatchStatus.COMPLETED) {
      return;
    }
    if (last != null && (last.isRunning() || last.getStatus() == BatchStatus.UNKNOWN)) {
      giveUp(last);
    }
    JobExecution done;
    try {
      done = operator.start(new JobBuilder(name, runs).start(work.apply(runs)).build(), parameters);
    } catch (JobExecutionException refused) {
      throw new IllegalStateException(name + " cannot start now: " + id, refused);
    }
    if (done.getStatus() != BatchStatus.COMPLETED) {
      throw broken(name, id, done.getAllFailureExceptions());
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
      throw new IllegalStateException("another worker has run " + last.getId());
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

  private static RuntimeException broken(String name, UUID id, List<Throwable> failures) {
    return !failures.isEmpty() && failures.getFirst() instanceof RuntimeException first
        ? first
        : new IllegalStateException(
            name + " did not come to its end: " + id,
            failures.isEmpty() ? null : failures.getFirst());
  }
}
