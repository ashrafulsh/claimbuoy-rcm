package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.SessionEvent;
import io.claimbuoy.billing.adapter.in.web.generated.SessionEventsApi;
import io.claimbuoy.billing.application.SignIns;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class SessionEventsController implements SessionEventsApi {

  private final SignIns signIns;

  SessionEventsController(SignIns signIns) {
    this.signIns = signIns;
  }

  @Override
  public ResponseEntity<Void> recordSessionEvent(UUID tenant, SessionEvent event) {
    switch (event.getKind()) {
      case SIGNED_IN -> signIns.signedIn(tenant, event.getSubject());
      case SIGNED_OUT -> signIns.signedOut(tenant, event.getSubject());
    }
    return ResponseEntity.noContent().build();
  }
}
