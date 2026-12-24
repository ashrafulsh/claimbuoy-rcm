package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.SystemCheck;
import io.claimbuoy.billing.adapter.in.web.generated.SystemCheckId;
import io.claimbuoy.billing.adapter.in.web.generated.SystemChecksApi;
import io.claimbuoy.billing.adapter.in.web.generated.TierResult;
import io.claimbuoy.billing.adapter.in.web.generated.TierResult.StateEnum;
import io.claimbuoy.billing.adapter.in.web.generated.TierResult.TierEnum;
import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.domain.CheckStatus;
import io.claimbuoy.billing.domain.Tier;
import java.time.Clock;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Profile("slice")
class SystemCheckController implements SystemChecksApi {

  private final SystemChecks checks;
  private final Clock clock;

  SystemCheckController(SystemChecks checks, Clock clock) {
    this.checks = checks;
    this.clock = clock;
  }

  @Override
  public ResponseEntity<SystemCheckId> startSystemCheck() {
    return ResponseEntity.accepted().body(new SystemCheckId(checks.start()));
  }

  @Override
  public ResponseEntity<SystemCheck> getSystemCheck(UUID id) {
    io.claimbuoy.billing.domain.SystemCheck check =
        checks.find(id).orElseThrow(() -> new CheckNotFound(id));
    CheckStatus status = check.statusAt(clock.instant());
    return ResponseEntity.ok(
        new SystemCheck(
            id,
            SystemCheck.StatusEnum.valueOf(status.name()),
            check.startedAt(),
            Arrays.stream(Tier.values()).map(tier -> result(tier, check, status)).toList()));
  }

  private static TierResult result(
      Tier tier, io.claimbuoy.billing.domain.SystemCheck check, CheckStatus status) {
    TierResult result = new TierResult(TierEnum.valueOf(tier.name()), state(tier, check, status));
    check.millisecondsOf(tier).ifPresent(result::setMilliseconds);
    return result;
  }

  private static StateEnum state(
      Tier tier, io.claimbuoy.billing.domain.SystemCheck check, CheckStatus status) {
    if (!check.expects(tier)) {
      return StateEnum.OFF;
    }
    if (check.millisecondsOf(tier).isPresent()) {
      return StateEnum.ANSWERED;
    }
    return status == CheckStatus.RUNNING ? StateEnum.WAITING : StateEnum.MISSING;
  }
}
