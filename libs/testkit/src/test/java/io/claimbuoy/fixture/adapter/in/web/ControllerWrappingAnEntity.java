package io.claimbuoy.fixture.adapter.in.web;

import io.claimbuoy.fixture.adapter.out.jpa.StoredClaim;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ControllerWrappingAnEntity {

  @GetMapping("/claims/first")
  public ClaimPage first() {
    return new ClaimPage(new StoredClaim());
  }

  public record ClaimPage(StoredClaim claim) {}
}
