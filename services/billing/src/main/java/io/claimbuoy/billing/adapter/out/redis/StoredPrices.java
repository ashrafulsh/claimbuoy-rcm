package io.claimbuoy.billing.adapter.out.redis;

import io.claimbuoy.billing.application.PriceCache;
import io.claimbuoy.billing.domain.pricing.Fee;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

@Component
class StoredPrices implements PriceCache {

  private record Kept(UUID tenant, List<Fee> fees) {}

  private static final Logger LOG = LoggerFactory.getLogger(StoredPrices.class);
  private static final Duration KEPT = Duration.ofMinutes(10);

  private final StringRedisTemplate redis;
  private final JsonMapper json;
  private final SingleFlight<List<Fee>> reads = new SingleFlight<>();

  StoredPrices(StringRedisTemplate redis, JsonMapper json) {
    this.redis = redis;
    this.json = json;
  }

  @Override
  public List<Fee> of(
      UUID contract, int version, Set<String> codes, Function<Set<String>, List<Fee>> stored) {
    UUID tenant = TenantContext.require().tenant();
    String prefix = "cb:%s:price:%s:%d:".formatted(tenant, contract, version);
    Set<String> missing = new TreeSet<>(codes);
    List<Fee> found = new ArrayList<>();
    known(tenant, prefix, List.copyOf(missing))
        .forEach(
            (code, fees) -> {
              missing.remove(code);
              found.addAll(fees);
            });
    if (!missing.isEmpty()) {
      found.addAll(
          reads.once(
              prefix + missing,
              () -> {
                List<Fee> fresh = List.copyOf(stored.apply(missing));
                keep(tenant, prefix, fresh);
                return fresh;
              }));
    }
    return found;
  }

  private Map<String, List<Fee>> known(UUID tenant, String prefix, List<String> codes) {
    List<String> answers;
    try {
      answers = redis.opsForValue().multiGet(codes.stream().map(prefix::concat).toList());
    } catch (DataAccessException outage) {
      warn(outage);
      return Map.of();
    }
    Map<String, List<Fee>> found = new HashMap<>();
    for (int at = 0; at < codes.size(); at++) {
      if (answers.get(at) != null) {
        Kept kept = json.readValue(answers.get(at), Kept.class);
        if (kept.tenant().equals(tenant)) {
          found.put(codes.get(at), kept.fees());
        } else {
          LOG.error("a stored price belongs to somebody else");
        }
      }
    }
    return found;
  }

  private void keep(UUID tenant, String prefix, List<Fee> fees) {
    if (fees.isEmpty()) {
      return;
    }
    Map<String, List<Fee>> byCode = fees.stream().collect(Collectors.groupingBy(Fee::code));
    try {
      redis.executePipelined(
          (RedisCallback<Void>)
              open -> {
                byCode.forEach(
                    (code, ofCode) ->
                        open.stringCommands()
                            .setEx(
                                bytes(prefix + code),
                                KEPT.toSeconds(),
                                bytes(json.writeValueAsString(new Kept(tenant, ofCode)))));
                return null;
              });
    } catch (DataAccessException outage) {
      warn(outage);
    }
  }

  private static byte[] bytes(String text) {
    return text.getBytes(StandardCharsets.UTF_8);
  }

  private static void warn(DataAccessException outage) {
    LOG.atWarn()
        .addKeyValue("failure", outage.getClass().getSimpleName())
        .log("the cache of prices does not answer");
  }
}
