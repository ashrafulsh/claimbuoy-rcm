package io.claimbuoy.billing.adapter.out.redis;

import io.claimbuoy.billing.application.RuleSetStore.InUse;
import io.claimbuoy.billing.application.RuleSetStore.KeptRule;
import io.claimbuoy.billing.application.RulesCache;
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
class StoredRules implements RulesCache {

  private record Kept(UUID tenant, UUID set, List<KeptRule> rules) {}

  private static final Logger LOG = LoggerFactory.getLogger(StoredRules.class);
  private static final Duration KEPT = Duration.ofHours(24);

  private final StringRedisTemplate redis;
  private final JsonMapper json;
  private final SingleFlight<List<KeptRule>> reads = new SingleFlight<>();

  StoredRules(StringRedisTemplate redis, JsonMapper json) {
    this.redis = redis;
    this.json = json;
  }

  @Override
  public List<KeptRule> of(InUse set, Supplier<List<KeptRule>> stored) {
    UUID tenant = TenantContext.require().tenant();
    String key = "cb:%s:rules:%d".formatted(tenant, set.number());
    return reads.once(
        key + set.id(),
        () -> {
          List<KeptRule> known = known(key, tenant, set.id());
          if (known != null) {
            return known;
          }
          List<KeptRule> fresh = stored.get();
          keep(key, new Kept(tenant, set.id(), fresh));
          return fresh;
        });
  }

  private List<KeptRule> known(String key, UUID tenant, UUID set) {
    try {
      String text = redis.opsForValue().get(key);
      Kept kept = text == null ? null : json.readValue(text, Kept.class);
      return kept != null && tenant.equals(kept.tenant()) && set.equals(kept.set())
          ? kept.rules()
          : null;
    } catch (DataAccessException outage) {
      warn(outage);
      return null;
    }
  }

  private void keep(String key, Kept kept) {
    try {
      redis.opsForValue().set(key, json.writeValueAsString(kept), KEPT);
    } catch (DataAccessException outage) {
      warn(outage);
    }
  }

  private static void warn(DataAccessException outage) {
    LOG.atWarn()
        .addKeyValue("failure", outage.getClass().getSimpleName())
        .log("the cache of rules does not answer");
  }
}
