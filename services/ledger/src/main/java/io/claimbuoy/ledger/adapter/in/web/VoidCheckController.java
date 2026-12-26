package io.claimbuoy.ledger.adapter.in.web;

import io.claimbuoy.ledger.adapter.in.web.generated.EntryKind;
import io.claimbuoy.ledger.adapter.in.web.generated.VoidAnswer;
import io.claimbuoy.ledger.adapter.in.web.generated.VoidChecksApi;
import io.claimbuoy.ledger.adapter.in.web.generated.VoidQuestion;
import io.claimbuoy.ledger.application.Charges;
import io.claimbuoy.platform.web.Faults;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VoidCheckController implements VoidChecksApi {

  private final Charges charges;

  VoidCheckController(Charges charges) {
    this.charges = charges;
  }

  @Override
  public ResponseEntity<VoidAnswer> checkVoid(UUID tenant, VoidQuestion question) {
    new Faults()
        .unless(question.getEncounterId() != null, "#/encounterId", "Name the visit.")
        .raise();
    return ResponseEntity.ok(
        charges
            .standing(question.getEncounterId())
            .map(
                kinds ->
                    new VoidAnswer(
                        false,
                        kinds.stream()
                            .sorted()
                            .map(kind -> EntryKind.valueOf(kind.name()))
                            .toList()))
            .orElseGet(() -> new VoidAnswer(true, List.of())));
  }
}
