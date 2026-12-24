package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.GrantsApi;
import io.claimbuoy.billing.adapter.in.web.generated.PersonGrants;
import io.claimbuoy.billing.adapter.in.web.generated.Role;
import io.claimbuoy.platform.web.Grants;
import io.claimbuoy.platform.web.GrantsSource;
import io.claimbuoy.platform.web.Problems;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class GrantsController implements GrantsApi {

  private final GrantsSource source;

  GrantsController(GrantsSource source) {
    this.source = source;
  }

  @Override
  public ResponseEntity<PersonGrants> getGrants(UUID subject, UUID tenant) {
    Grants grants = source.of(tenant, subject).orElseThrow(Problems::notFound);
    return ResponseEntity.ok(
        new PersonGrants(
            grants.user(),
            grants.roles().stream().sorted().map(Role::fromValue).toList(),
            grants.allPractices(),
            grants.practices().stream().sorted().toList()));
  }
}
