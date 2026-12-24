package io.claimbuoy.billing.adapter.out.redis;

import io.claimbuoy.billing.application.GrantsCache;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.web.Grants;
import io.claimbuoy.platform.web.GrantsSource;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

@Component
class StoredGrants implements GrantsSource, GrantsCache {

  private record Kept(UUID tenant, UUID subject, Grants grants) {}

  private static final Logger LOG = LoggerFactory.getLogger(StoredGrants.class);
  private static final Duration KEPT = Duration.ofMinutes(5);
  private static final Duration READS_IN_FLIGHT = Duration.ofSeconds(10);
  private static final String CHANGED = "changed";

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final StringRedisTemplate redis;
  private final JsonMapper json;
  private final Map<String, CompletableFuture<Optional<Grants>>> running =
      new ConcurrentHashMap<>();

  StoredGrants(
      JdbcClient database,
      PlatformTransactionManager transactions,
      StringRedisTemplate redis,
      JsonMapper json) {
    this.database = database;
    this.transaction = new TransactionTemplate(transactions);
    this.redis = redis;
    this.json = json;
  }

  @Override
  public Optional<Grants> of(UUID tenant, UUID subject) {
    String key = key(tenant, subject);
    String kept = fromRedis(() -> redis.opsForValue().get(key));
    if (kept != null && !kept.equals(CHANGED)) {
      Kept known = json.readValue(kept, Kept.class);
      if (known.tenant().equals(tenant) && known.subject().equals(subject)) {
        return Optional.of(known.grants());
      }
      LOG.error("the stored grants belong to somebody else");
    }
    return once(key, () -> read(tenant, subject, key));
  }

  @Override
  public void forget(UUID tenant, UUID subject) {
    String key = key(tenant, subject);
    fromRedis(
        () -> {
          redis.opsForValue().set(key, CHANGED, READS_IN_FLIGHT);
          return key;
        });
  }

  private Optional<Grants> once(String key, Supplier<Optional<Grants>> read) {
    CompletableFuture<Optional<Grants>> mine = new CompletableFuture<>();
    CompletableFuture<Optional<Grants>> other = running.putIfAbsent(key, mine);
    if (other != null) {
      try {
        return other.join();
      } catch (CompletionException failed) {
        throw failed.getCause() instanceof RuntimeException cause ? cause : failed;
      }
    }
    try {
      Optional<Grants> found = read.get();
      mine.complete(found);
      return found;
    } catch (RuntimeException failure) {
      mine.completeExceptionally(failure);
      throw failure;
    } finally {
      running.remove(key);
    }
  }

  private Optional<Grants> read(UUID tenant, UUID subject, String key) {
    Optional<Grants> found =
        TenantContext.<Optional<Grants>, RuntimeException>call(
            TenantScope.wholeTenant(tenant), () -> transaction.execute(status -> stored(subject)));
    found.ifPresent(
        grants ->
            fromRedis(
                () ->
                    redis
                        .opsForValue()
                        .setIfAbsent(
                            key,
                            json.writeValueAsString(new Kept(tenant, subject, grants)),
                            KEPT)));
    return found;
  }

  private Optional<Grants> stored(UUID subject) {
    return database
        .sql(
            """
            select u.id, u.all_practices,
                   array(select r.role from user_role r where r.user_id = u.id) as roles,
                   array(select p.practice_id from user_practice p where p.user_id = u.id) as practices
              from app_user u
              join tenant_registry t on t.id = u.tenant_id and t.status = 'ACTIVE'
             where u.subject = :subject and u.status = 'ACTIVE'
            """)
        .param("subject", subject)
        .query(
            (row, number) -> {
              Set<String> roles = Set.of((String[]) row.getArray("roles").getArray());
              return new Grants(
                  row.getObject("id", UUID.class),
                  roles,
                  row.getBoolean("all_practices") || roles.contains("TENANT_ADMIN"),
                  Set.of((UUID[]) row.getArray("practices").getArray()));
            })
        .optional();
  }

  private static <T> T fromRedis(Supplier<T> call) {
    try {
      return call.get();
    } catch (DataAccessException outage) {
      LOG.atWarn()
          .addKeyValue("failure", outage.getClass().getSimpleName())
          .log("the grants cache does not answer");
      return null;
    }
  }

  private static String key(UUID tenant, UUID subject) {
    return "cb:" + tenant + ":grants:" + subject;
  }
}
