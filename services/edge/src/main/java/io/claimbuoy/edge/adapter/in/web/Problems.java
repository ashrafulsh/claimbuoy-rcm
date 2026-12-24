package io.claimbuoy.edge.adapter.in.web;

import java.io.IOException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice
@Order(Ordered.HIGHEST_PRECEDENCE)
class Problems {

  private static final Logger LOG = LoggerFactory.getLogger(Problems.class);

  @ExceptionHandler
  ProblemDetail noConnection(IOException outage) {
    return serviceUnavailable(outage);
  }

  @ExceptionHandler
  ProblemDetail refused(ResponseStatusException answer) {
    return answer.getStatusCode().isSameCodeAs(HttpStatus.GATEWAY_TIMEOUT)
        ? serviceUnavailable(answer)
        : answer.getBody();
  }

  private static ProblemDetail serviceUnavailable(Exception outage) {
    LOG.warn("a service behind the edge does not answer: {}", outage.toString());
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatus.SERVICE_UNAVAILABLE,
            "This part of ClaimBuoy does not answer. Try again in a moment.");
    problem.setType(URI.create("urn:claimbuoy:problem:service-unavailable"));
    return problem;
  }
}
