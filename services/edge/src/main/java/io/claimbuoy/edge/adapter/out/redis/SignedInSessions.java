package io.claimbuoy.edge.adapter.out.redis;

import java.time.Duration;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.session.ReactiveSessionRepository;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class SignedInSessions {

  private static final Duration LONGEST_LOGIN = Duration.ofHours(8);

  private final ReactiveStringRedisTemplate redis;
  private final ReactiveSessionRepository<?> sessions;

  SignedInSessions(ReactiveStringRedisTemplate redis, ReactiveSessionRepository<?> sessions) {
    this.redis = redis;
    this.sessions = sessions;
  }

  public Mono<Void> remember(String login, String session) {
    return redis.opsForValue().set(key(login), session, LONGEST_LOGIN).then();
  }

  public Mono<Void> end(String login) {
    return redis.opsForValue().getAndDelete(key(login)).flatMap(sessions::deleteById);
  }

  private static String key(String login) {
    return "edge:login:" + login;
  }
}
