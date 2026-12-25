package io.claimbuoy.billing.adapter.out.redis;

import io.claimbuoy.billing.application.CodeCache;
import io.claimbuoy.billing.application.CodeSetStore.Listed;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class StoredCodes implements CodeCache {

  private record Kept(UUID tenant, List<Listed> listed) {}

  private static final Logger LOG = LoggerFactory.getLogger(StoredCodes.class);
  private static final Duration KEPT = Duration.ofHours(24);

  private final StringRedisTemplate redis;
  private final JsonMapper json;
  private final SingleFlight<List<Listed>> reads = new SingleFlight<>();

  StoredCodes(StringRedisTemplate redis, JsonMapper json) {
    this.redis = redis;
    this.json = json;
  }

  @Override
  public List<Listed> of(CodeSet set, String code, Supplier<List<Listed>> stored) {
    UUID tenant = TenantContext.require().tenant();
    String key = "cb:%s:code:%s:%s:%s".formatted(tenant, set.id(), set.version(), code);
    String kept = fromRedis(() -> redis.opsForValue().get(key));
    if (kept != null) {
      Kept known = json.readValue(kept, Kept.class);
      if (known.tenant().equals(tenant)) {
        return known.listed();
      }
      LOG.error("a stored code belongs to somebody else");
    }
    return reads.once(
        key,
        () -> {
          List<Listed> found = stored.get();
          if (!found.isEmpty()) {
            fromRedis(
                () -> {
                  redis
                      .opsForValue()
                      .set(key, json.writeValueAsString(new Kept(tenant, found)), KEPT);
                  return key;
                });
          }
          return found;
        });
  }

  private static String fromRedis(Supplier<String> call) {
    try {
      return call.get();
    } catch (DataAccessException outage) {
      LOG.atWarn()
          .addKeyValue("failure", outage.getClass().getSimpleName())
          .log("the cache of codes does not answer");
      return null;
    }
  }
}
