package io.claimbuoy.edge.adapter.out.redis;

import io.claimbuoy.edge.domain.SignedIn;
import java.time.Duration;
import java.util.List;
import java.util.function.BiFunction;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.session.ReactiveSessionRepository;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

@Component
public class SignedInSessions {

  static final String SIGN_OUTS = "edge:sign-outs";

  private static final Duration LONGEST_LOGIN = Duration.ofHours(8);
  private static final RedisScript<String> END =
      RedisScript.of(
          """
          local login = redis.call('getdel', KEYS[1])
          if login then redis.call('rpush', KEYS[2], login .. ' ' .. ARGV[1]) end
          return login
          """,
          String.class);

  private final ReactiveStringRedisTemplate redis;
  private final ReactiveSessionRepository<?> sessions;

  SignedInSessions(ReactiveStringRedisTemplate redis, ReactiveSessionRepository<?> sessions) {
    this.redis = redis;
    this.sessions = sessions;
  }

  public Mono<Void> remember(String login, SignedIn person) {
    return redis.opsForValue().set(key(login), person.kept(), LONGEST_LOGIN).then();
  }

  public Mono<Void> end(String login, String address) {
    return redis
        .execute(END, List.of(key(login), SIGN_OUTS), List.of(address))
        .next()
        .flatMap(kept -> sessions.deleteById(SignedIn.read(kept).session()));
  }

  public Mono<Void> tellSignOuts(BiFunction<SignedIn, String, Mono<Void>> tell) {
    return redis
        .opsForList()
        .index(SIGN_OUTS, 0)
        .flatMap(
            waiting ->
                Mono.defer(() -> tell.apply(SignedIn.read(waiting), addressIn(waiting)))
                    .onErrorResume(failure -> toTheEnd().then(Mono.error(failure)))
                    .then(redis.opsForList().remove(SIGN_OUTS, 1, waiting)))
        .repeatWhen(told -> told.takeWhile(one -> one > 0))
        .then();
  }

  private Mono<String> toTheEnd() {
    return redis
        .opsForList()
        .move(ListOperations.MoveFrom.fromHead(SIGN_OUTS), ListOperations.MoveTo.toTail(SIGN_OUTS));
  }

  private static String addressIn(String waiting) {
    return waiting.substring(waiting.lastIndexOf(' ') + 1);
  }

  private static String key(String login) {
    return "edge:signed-in:" + login;
  }
}
