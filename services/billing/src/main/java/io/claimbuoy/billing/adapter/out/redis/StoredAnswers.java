package io.claimbuoy.billing.adapter.out.redis;

import io.claimbuoy.billing.application.AnswerCache;
import io.claimbuoy.billing.domain.EligibilityCheck;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.time.Duration;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class StoredAnswers implements AnswerCache {

  private static final Logger LOG = LoggerFactory.getLogger(StoredAnswers.class);
  private static final Duration A_DAY = Duration.ofDays(1);

  private final StringRedisTemplate redis;

  StoredAnswers(StringRedisTemplate redis) {
    this.redis = redis;
  }

  @Override
  public Optional<UUID> of(UUID coverage, String serviceType, LocalDate onDate) {
    try {
      return Optional.ofNullable(redis.opsForValue().get(key(coverage, serviceType, onDate)))
          .map(kept -> UUID.fromString(kept.substring(kept.indexOf(' ') + 1)));
    } catch (DataAccessException outage) {
      warn(outage);
      return Optional.empty();
    }
  }

  @Override
  public void keep(EligibilityCheck check, Duration time) {
    try {
      redis
          .opsForValue()
          .set(
              key(check.coverageId(), check.serviceType(), check.onDate()),
              check.state() + " " + check.id(),
              time.compareTo(A_DAY) > 0 ? A_DAY : time);
    } catch (DataAccessException outage) {
      warn(outage);
    }
  }

  private static String key(UUID coverage, String serviceType, LocalDate onDate) {
    return "cb:%s:elig:%s:%s:%s"
        .formatted(TenantContext.require().tenant(), coverage, serviceType, onDate);
  }

  private static void warn(DataAccessException outage) {
    LOG.atWarn()
        .addKeyValue("failure", outage.getClass().getSimpleName())
        .log("the cache of eligibility answers does not answer");
  }
}
