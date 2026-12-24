package io.claimbuoy.billing.adapter.out.slice;

import io.claimbuoy.billing.application.CheckAnnouncer;
import io.claimbuoy.platform.slice.SliceEvent;
import io.claimbuoy.platform.slice.SliceMessages;
import java.time.Duration;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

@Component
@Profile("slice")
class SliceAnnouncer implements CheckAnnouncer {

  private static final String LAST = "cb:slice:last";
  private static final Duration KEPT = Duration.ofMinutes(1);

  private final SliceMessages messages;
  private final StringRedisTemplate redis;

  SliceAnnouncer(SliceMessages messages, StringRedisTemplate redis) {
    this.messages = messages;
    this.redis = redis;
  }

  @Override
  public void announceOnKafka(UUID checkId) {
    messages.publish(new SliceEvent(SliceEvent.Kind.STARTED, checkId));
  }

  @Override
  public void askPartner(UUID checkId) {
    messages.askPartner(checkId);
  }

  @Override
  public void rememberLast(UUID checkId) {
    redis.opsForValue().set(LAST, checkId.toString(), KEPT);
  }
}
