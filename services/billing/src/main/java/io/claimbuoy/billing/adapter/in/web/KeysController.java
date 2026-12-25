package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.KeysApi;
import io.claimbuoy.billing.adapter.in.web.generated.WrappedKey;
import io.claimbuoy.billing.application.TransitKeyReads;
import io.claimbuoy.platform.web.Caller;
import io.claimbuoy.platform.web.Problems;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class KeysController implements KeysApi {

  private final TransitKeyReads keys;

  KeysController(TransitKeyReads keys) {
    this.keys = keys;
  }

  @Override
  public ResponseEntity<WrappedKey> getTransitKey(Integer version, UUID tenant) {
    if (version < 1) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST, "version-invalid", "The versions of a key begin at 1.");
    }
    return keys.read(version, Caller.current().name())
        .map(key -> ResponseEntity.ok(new WrappedKey(version, key)))
        .orElseThrow(Problems::notFound);
  }
}
