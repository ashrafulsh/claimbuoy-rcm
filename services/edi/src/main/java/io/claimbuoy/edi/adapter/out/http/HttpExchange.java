package io.claimbuoy.edi.adapter.out.http;

import io.claimbuoy.edi.application.Exchange;
import io.claimbuoy.edi.application.ExchangeSignature;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClient.RequestBodySpec;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
class HttpExchange implements Exchange {

  private record Offers(List<Offer> files) {}

  private record Told(String sha256) {}

  private record Position(Standing state, Told receipt) {}

  private static final Logger LOG = LoggerFactory.getLogger(HttpExchange.class);
  private static final Duration CONNECT = Duration.ofSeconds(1);
  private static final Duration FOR_A_FILE = Duration.ofMinutes(5);
  private static final long SLOWEST_BYTES_A_SECOND = 256L * 1024;
  private static final int LONGEST_ANSWER = 1024 * 1024;
  private static final String NOTHING =
      "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
  private static final int QUESTIONS_AT_ONCE = 20;
  private static final MediaType X12 = MediaType.parseMediaType("application/edi-x12");
  private static final MediaType FHIR = MediaType.parseMediaType("application/fhir+json");
  private static final Pattern FILE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,99}");
  private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

  private final HttpClient connections =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .connectTimeout(CONNECT)
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();
  private final Semaphore questions = new Semaphore(QUESTIONS_AT_ONCE);
  private final CircuitBreakerRegistry breakers =
      CircuitBreakerRegistry.of(
          CircuitBreakerConfig.custom()
              .slidingWindowSize(20)
              .minimumNumberOfCalls(10)
              .failureRateThreshold(50)
              .waitDurationInOpenState(Duration.ofSeconds(30))
              .permittedNumberOfCallsInHalfOpenState(2)
              .ignoreExceptions(PartnerRefused.class)
              .build());
  private final RestClient client;
  private final Duration patience;
  private final Duration whileAPersonWaits;
  private final Set<String> origins;
  private final JsonMapper json;
  private final Clock clock;

  HttpExchange(
      RestClient.Builder builder,
      @Value("${claimbuoy.partner-origins}") Set<String> origins,
      @Value("${claimbuoy.partner-patience:PT30S}") Duration patience,
      @Value("${claimbuoy.live-patience}") Duration whileAPersonWaits,
      JsonMapper json,
      Clock clock) {
    this.client = builder.build();
    this.patience = patience;
    this.whileAPersonWaits = whileAPersonWaits;
    this.origins = Set.copyOf(origins);
    this.json = json;
    this.clock = clock;
  }

  private RestClient within(Duration limit) {
    JdkClientHttpRequestFactory calls = new JdkClientHttpRequestFactory(connections);
    calls.setReadTimeout(limit);
    return client.mutate().requestFactory(calls).build();
  }

  @Override
  public boolean mayBeCalled(String address) {
    try {
      URI given = URI.create(address);
      return address.length() <= 200
          && given.getRawPath() != null
          && given.getRawPath().matches("(/[A-Za-z0-9_-]+)*")
          && given.getRawQuery() == null
          && given.getRawFragment() == null
          && origins.contains(given.getScheme() + "://" + given.getRawAuthority());
    } catch (IllegalArgumentException wrong) {
      return false;
    }
  }

  @Override
  public List<Offer> offers(Line line) {
    return offers(line, patience);
  }

  @Override
  public void reach(Line line, Duration limit) {
    offers(line, limit);
  }

  private List<Offer> offers(Line line, Duration limit) {
    Offers offers = answer(request(line, limit, HttpMethod.GET, "/out", NOTHING), Offers.class);
    if (offers.files() == null) {
      throw new PartnerAway("the partner did not answer as agreed", null);
    }
    List<Offer> right = offers.files().stream().filter(HttpExchange::isRight).toList();
    if (right.size() < offers.files().size()) {
      LOG.atWarn().addKeyValue("partner", line.partner()).log("a partner offers unusable files");
    }
    return right;
  }

  private static boolean isRight(Offer offer) {
    return offer != null
        && offer.id() != null
        && FILE_ID.matcher(offer.id()).matches()
        && offer.sha256() != null
        && HASH.matcher(offer.sha256()).matches();
  }

  @Override
  public <T> T fetch(Line line, String file, Reader<T> reader) {
    return call(request(line, FOR_A_FILE, HttpMethod.GET, "/out/" + file, NOTHING), reader::read);
  }

  @Override
  public void confirm(Line line, String file) {
    call(
        request(line, patience, HttpMethod.POST, "/out/" + file + "/confirm", NOTHING),
        content -> true);
  }

  @Override
  public Receipt send(
      Line line, String name, String sha256, long size, InputStream content, Duration longest) {
    Duration fair = patience.plusSeconds(size / SLOWEST_BYTES_A_SECOND);
    Duration limit = fair.compareTo(longest) < 0 ? fair : longest;
    RequestBodySpec request =
        request(line, limit, HttpMethod.PUT, "/in/" + name, sha256)
            .contentType(MediaType.APPLICATION_OCTET_STREAM)
            .contentLength(size)
            .body(content::transferTo);
    return new Receipt(Standing.RECEIVED, answer(request, Told.class).sha256());
  }

  @Override
  public Receipt standing(Line line, int controlNumber) {
    Position position =
        answer(
            request(
                line,
                patience,
                HttpMethod.GET,
                "/in/status?isa=%09d".formatted(controlNumber),
                NOTHING),
            Position.class);
    if (position.state() == null
        || position.state() == Standing.RECEIVED && position.receipt() == null) {
      throw new PartnerAway("the partner did not answer as agreed", null);
    }
    return new Receipt(
        position.state(), position.receipt() == null ? null : position.receipt().sha256());
  }

  @Override
  public byte[] ask(Line line, byte[] question, boolean isRepeated) {
    return guarded(
        line,
        isRepeated,
        () -> call(question(line, "/realtime", X12, question), HttpExchange::whole));
  }

  @Override
  public byte[] askFhir(Line line, String operation, byte[] question, boolean isRepeated) {
    return guarded(
        line,
        isRepeated,
        () ->
            call(
                question(line, operation, FHIR, question).accept(FHIR),
                HttpExchange::requireRightOrExplained,
                HttpExchange::whole));
  }

  private byte[] guarded(Line line, boolean isRepeated, Supplier<byte[]> call) {
    if (!questions.tryAcquire()) {
      throw new PartnerAway("too many questions wait for an answer", null);
    }
    try {
      CircuitBreaker breaker = breakers.circuitBreaker(line.partner().toString());
      return isRepeated ? repeated(breaker, call) : breaker.executeSupplier(call);
    } catch (CallNotPermittedException open) {
      throw new PartnerAway("the partner failed too often a moment ago", null);
    } finally {
      questions.release();
    }
  }

  private static byte[] repeated(CircuitBreaker breaker, Supplier<byte[]> call) {
    breaker.acquirePermission();
    try {
      return call.get();
    } finally {
      breaker.releasePermission();
    }
  }

  private RequestBodySpec question(Line line, String path, MediaType type, byte[] question) {
    return request(line, whileAPersonWaits, HttpMethod.POST, path, sha256(question))
        .contentType(type)
        .body(question);
  }

  private static byte[] whole(InputStream content) throws IOException {
    byte[] body = content.readNBytes(LONGEST_ANSWER + 1);
    if (body.length > LONGEST_ANSWER) {
      throw new UncheckedIOException(new IOException("the answer is too long"));
    }
    return body;
  }

  private static String sha256(byte[] content) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  private RequestBodySpec request(
      Line line, Duration limit, HttpMethod method, String path, String bodyHash) {
    if (!mayBeCalled(line.address())) {
      throw new PartnerAway("the address is not on the list of allowed partners", null);
    }
    URI address = URI.create(line.address() + path);
    String signed =
        address.getRawPath() + (address.getRawQuery() == null ? "" : "?" + address.getRawQuery());
    String time = String.valueOf(clock.instant().getEpochSecond());
    return within(limit)
        .method(method)
        .uri(address)
        .header("X-CB-Timestamp", time)
        .header(
            "X-CB-Signature",
            ExchangeSignature.of(line.secret(), time, method.name(), signed, bodyHash));
  }

  private <T> T answer(RequestBodySpec request, Class<T> type) {
    return call(
        request,
        content -> {
          T read = json.readValue(whole(content), type);
          if (read == null) {
            throw new IOException("the answer is empty");
          }
          return read;
        });
  }

  @FunctionalInterface
  private interface Use<T> {
    T of(InputStream content) throws IOException;
  }

  private static void requireRight(int status) {
    if (status >= 500 || status == 408 || status == 429) {
      throw new PartnerAway("the partner answered with " + status, null);
    }
    if (status < 200 || status >= 300) {
      throw new PartnerRefused(status);
    }
  }

  private static void requireRightOrExplained(int status) {
    if (status != 400 && status != 422) {
      requireRight(status);
    }
  }

  private static <T> T call(RequestBodySpec request, Use<T> use) {
    return call(request, HttpExchange::requireRight, use);
  }

  private static <T> T call(RequestBodySpec request, IntConsumer check, Use<T> use) {
    try {
      return request.exchange(
          (sent, response) -> {
            try (InputStream content = response.getBody()) {
              check.accept(response.getStatusCode().value());
              return use.of(content);
            }
          });
    } catch (ResourceAccessException | UncheckedIOException | JacksonException broken) {
      throw new PartnerAway("the partner cannot be reached or did not answer as agreed", broken);
    }
  }
}
