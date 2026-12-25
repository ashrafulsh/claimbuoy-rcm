package io.claimbuoy.platform.web;

import java.net.URI;
import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.dao.UncategorizedDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class Problems extends ResponseEntityExceptionHandler {

  static final String TYPE = "urn:claimbuoy:problem:";

  private static final Logger LOG = LoggerFactory.getLogger(Problems.class);
  private static final Set<String> CANNOT_BE_STORED_AS_TEXT = Set.of("22021", "22P05");
  private static final String LOCK_NOT_FREE = "55P03";

  public record Fault(String pointer, String detail) {}

  @ExceptionHandler({
    DataAccessResourceFailureException.class,
    CannotCreateTransactionException.class,
    TransactionSystemException.class
  })
  ProblemDetail databaseUnavailable(RuntimeException outage) {
    LOG.warn("database cannot be reached", outage);
    return of(
        HttpStatus.SERVICE_UNAVAILABLE,
        "database-unavailable",
        "The database cannot be reached. Try again in a moment.");
  }

  @ExceptionHandler
  ProblemDetail rowBusy(PessimisticLockingFailureException waitedTooLong) {
    LOG.warn("a lock was not free in time", waitedTooLong);
    return of(
        HttpStatus.CONFLICT,
        "changing-now",
        "Somebody else is changing the same data. Try again in a moment.");
  }

  @ExceptionHandler
  ProblemDetail databaseRefused(UncategorizedDataAccessException refused) {
    return refused.getRootCause() instanceof SQLException cause
            && LOCK_NOT_FREE.equals(cause.getSQLState())
        ? rowBusy(new CannotAcquireLockException("the database gave up waiting", refused))
        : unexpected(refused);
  }

  @ExceptionHandler
  ProblemDetail stale(OptimisticLockingFailureException overtaken) {
    return EntityTags.stale().getBody();
  }

  @ExceptionHandler
  ProblemDetail textInvalid(DataIntegrityViolationException refused) {
    if (refused.getRootCause() instanceof SQLException cause
        && CANNOT_BE_STORED_AS_TEXT.contains(cause.getSQLState())) {
      return textInvalid().getBody();
    }
    return unexpected(refused);
  }

  @ExceptionHandler
  ProblemDetail queryInvalid(InvalidParameterException refused) {
    return of(HttpStatus.BAD_REQUEST, "query-invalid", "The part after the ? cannot be read.");
  }

  @ExceptionHandler
  ProblemDetail unexpected(Exception failure) {
    LOG.error("a call ended with an error nobody expected", failure);
    return of(
        HttpStatus.INTERNAL_SERVER_ERROR,
        "internal-error",
        "Something went wrong here. Try again, and tell us if it stays.");
  }

  public static ProblemDetail of(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setType(URI.create(TYPE + code));
    return problem;
  }

  public static ErrorResponseException refusal(HttpStatus status, String code, String detail) {
    return new ErrorResponseException(status, of(status, code, detail), null);
  }

  public static ErrorResponseException notFound() {
    return refusal(HttpStatus.NOT_FOUND, "not-found", "There is nothing at this address for you.");
  }

  static ErrorResponseException textInvalid() {
    return refusal(
        HttpStatus.BAD_REQUEST, "text-invalid", "A text has a character that cannot be stored.");
  }

  public static ErrorResponseException faults(String code, String detail, List<Fault> faults) {
    ProblemDetail problem = of(HttpStatus.UNPROCESSABLE_CONTENT, code, detail);
    problem.setProperty("errors", faults);
    return new ErrorResponseException(HttpStatus.UNPROCESSABLE_CONTENT, problem, null);
  }

  public static ErrorResponseException below(ErrorResponseException refused, String field) {
    ProblemDetail problem = refused.getBody();
    if (problem.getProperties() != null
        && problem.getProperties().get("errors") instanceof List<?> faults) {
      problem.setProperty(
          "errors",
          faults.stream()
              .map(Fault.class::cast)
              .map(fault -> new Fault("#/" + field + fault.pointer().substring(1), fault.detail()))
              .toList());
    }
    return refused;
  }

  public static boolean violates(DataAccessException refused, String constraint) {
    return refused.getMostSpecificCause().getMessage().contains('"' + constraint + '"');
  }
}
