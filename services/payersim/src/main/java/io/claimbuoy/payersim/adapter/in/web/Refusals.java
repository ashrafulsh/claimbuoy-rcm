package io.claimbuoy.payersim.adapter.in.web;

import io.claimbuoy.payersim.application.Refusal;
import java.net.URI;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class Refusals {

  @ExceptionHandler
  ProblemDetail refused(Refusal refusal) {
    ProblemDetail problem =
        ProblemDetail.forStatusAndDetail(
            HttpStatusCode.valueOf(refusal.status()), refusal.getMessage());
    problem.setType(URI.create("urn:claimbuoy:problem:" + refusal.type()));
    return problem;
  }
}
