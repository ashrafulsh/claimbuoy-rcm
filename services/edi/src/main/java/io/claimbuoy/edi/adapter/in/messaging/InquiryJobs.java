package io.claimbuoy.edi.adapter.in.messaging;

import io.claimbuoy.edi.application.Authorizations;
import io.claimbuoy.edi.application.Inquiries;
import io.claimbuoy.edi.application.StatusInquiries;
import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.JobWorker;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class InquiryJobs implements JobWorker {

  private record Check(UUID checkId, String trace) {}

  private record Request(UUID authorizationId, String trace, int round) {}

  private record Status(UUID inquiryId, UUID claimId, String trace) {}

  private static final int AT_ONCE = 4;

  private final Inquiries checks;
  private final Authorizations authorizations;
  private final StatusInquiries claims;

  InquiryJobs(Inquiries checks, Authorizations authorizations, StatusInquiries claims) {
    this.checks = checks;
    this.authorizations = authorizations;
    this.claims = claims;
  }

  @Override
  public String queue() {
    return "cb.edi.inquiry";
  }

  @Override
  public boolean isLeased() {
    return true;
  }

  @Override
  public int atOnce() {
    return AT_ONCE;
  }

  @Override
  public void handle(Event job) {
    switch (job.eventType()) {
      case "RequestAuthorization" -> {
        Request wanted = job.payload(Request.class);
        authorizations.ask(wanted.authorizationId(), wanted.trace(), wanted.round());
      }
      case "CheckClaimStatus" -> {
        Status wanted = job.payload(Status.class);
        claims.askAgain(wanted.inquiryId(), wanted.claimId(), wanted.trace());
      }
      default -> {
        Check wanted = job.payload(Check.class);
        checks.askAgain(wanted.checkId(), wanted.trace());
      }
    }
  }
}
