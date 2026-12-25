package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.Me;
import io.claimbuoy.billing.adapter.in.web.generated.MeApi;
import io.claimbuoy.billing.adapter.in.web.generated.PracticeName;
import io.claimbuoy.billing.adapter.in.web.generated.Role;
import io.claimbuoy.billing.adapter.in.web.generated.TenantName;
import io.claimbuoy.billing.application.Workplaces;
import io.claimbuoy.billing.application.Workplaces.Workplace;
import io.claimbuoy.platform.web.Caller;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class MeController implements MeApi {

  private final Workplaces workplaces;

  MeController(Workplaces workplaces) {
    this.workplaces = workplaces;
  }

  @Override
  public ResponseEntity<Me> getMe() {
    Caller caller = Caller.current();
    Me me =
        new Me(
            caller.scope().actor(),
            caller.name(),
            caller.roles().stream().sorted().map(Role::fromValue).toList(),
            caller.permissions().stream().sorted().toList(),
            caller.scope().allPractices(),
            List.of());
    if (caller.isPlatform()) {
      return ResponseEntity.ok(me);
    }
    Workplace workplace = workplaces.current();
    return ResponseEntity.ok(
        me.tenant(new TenantName(workplace.tenant().id(), workplace.tenant().name()))
            .practices(
                workplace.practices().stream()
                    .map(
                        practice ->
                            new PracticeName(
                                practice.id(),
                                practice.code(),
                                practice.name(),
                                practice.timeZone()))
                    .toList()));
  }
}
