package io.claimbuoy.platform.crypto;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.ServiceToken;
import java.security.PrivateKey;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

final class TransitKeys {

  private record Id(UUID tenant, int version) {}

  private record Held(DataKey key, Instant until) {}

  private record Answer(byte[] key) {}

  private final RestClient billing;
  private final ServiceToken token;
  private final PrivateKey own;
  private final Clock clock;
  private final Map<Id, Held> known = new ConcurrentHashMap<>();

  TransitKeys(RestClient billing, ServiceToken token, PrivateKey own, Clock clock) {
    this.billing = billing;
    this.token = token;
    this.own = own;
    this.clock = clock;
  }

  DataKey of(int version) {
    Id id = new Id(TenantContext.require().tenant(), version);
    Held held = known.get(id);
    Instant now = clock.instant();
    if (held == null || !now.isBefore(held.until())) {
      known.values().removeIf(old -> !now.isBefore(old.until()));
      held = new Held(fetch(id), now.plus(TenantKeys.KEPT));
      known.put(id, held);
    }
    return held.key();
  }

  private DataKey fetch(Id id) {
    Answer answer;
    try {
      answer =
          billing
              .get()
              .uri("/internal/v1/keys/transit/{version}", id.version())
              .headers(headers -> headers.setBearerAuth(token.get()))
              .header("X-CB-Tenant", id.tenant().toString())
              .retrieve()
              .requiredBody(Answer.class);
    } catch (HttpClientErrorException.NotFound unknown) {
      throw new UnreadableValue("there is no transit key of version " + id.version());
    }
    byte[] secret = KeyWrap.unwrap(own, id.tenant(), id.version(), answer.key());
    return new DataKey(id.version(), new SecretKeySpec(secret, "AES"));
  }
}
