package io.claimbuoy.fixture.adapter.in.web;

import io.claimbuoy.fixture.adapter.out.jpa.StoredClaim;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ControllerReturningEntities {

  @GetMapping("/claims")
  public ResponseEntity<List<StoredClaim>> claims() {
    return ResponseEntity.ok(List.of());
  }
}
