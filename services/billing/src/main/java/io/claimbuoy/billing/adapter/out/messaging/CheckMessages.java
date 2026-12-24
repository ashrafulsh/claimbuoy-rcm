package io.claimbuoy.billing.adapter.out.messaging;

import io.claimbuoy.billing.application.CheckAnnouncer;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
class CheckMessages implements CheckAnnouncer {

  private record CheckId(UUID checkId) {}

  private static final String LAST = "cb:check:last";
  private static final Duration KEPT = Duration.ofMinutes(1);

  private final Outbox outbox;
  private final StringRedisTemplate redis;

  CheckMessages(Outbox outbox, StringRedisTemplate redis) {
    this.outbox = outbox;
    this.redis = redis;
  }

  @Override
  public void announce(UUID checkId) {
    CheckId payload = new CheckId(checkId);
    outbox.publish(
        List.of(new Message("cb.platform.check.v1", "SystemCheckStarted", checkId, null, payload)));
    outbox.enqueue(List.of(new Message("cb.platform.ping", "PartnerPing", checkId, null, payload)));
  }

  @Override
  public void rememberLast(UUID checkId) {
    redis.opsForValue().set(LAST, checkId.toString(), KEPT);
  }
}
