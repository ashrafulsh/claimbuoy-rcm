package io.claimbuoy.edi.adapter.out.http;

import io.claimbuoy.edi.application.Exchange;
import io.claimbuoy.edi.application.ExchangeSignature;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Set;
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
  private static final Pattern FILE_ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]{0,99}");
  private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");

  private final HttpClient connections =
      HttpClient.newBuilder()
          .version(HttpClient.Version.HTTP_1_1)
          .connectTimeout(CONNECT)
          .followRedirects(HttpClient.Redirect.NEVER)
          .build();
  private final RestClient client;
  private final Duration patience;
  private final Set<String> origins;
  private final JsonMapper json;
  private final Clock clock;

  HttpExchange(
      RestClient.Builder builder,
      @Value("${claimbuoy.partner-origins}") Set<String> origins,
      @Value("${claimbuoy.partner-patience:PT30S}") Duration patience,
      JsonMapper json,
      Clock clock) {
    this.client = builder.build();
    this.patience = patience;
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
  public Receipt send(Line line, String name, String sha256, long size, InputStream content) {
    Duration limit = patience.plusSeconds(size / SLOWEST_BYTES_A_SECOND);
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
          byte[] body = content.readNBytes(LONGEST_ANSWER + 1);
          if (body.length > LONGEST_ANSWER) {
            throw new IOException("the answer is too long");
          }
          T read = json.readValue(body, type);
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

  private static <T> T call(RequestBodySpec request, Use<T> use) {
    try {
      return request.exchange(
          (sent, response) -> {
            try (InputStream content = response.getBody()) {
              requireRight(response.getStatusCode().value());
              return use.of(content);
            }
          });
    } catch (ResourceAccessException | UncheckedIOException | JacksonException broken) {
      throw new PartnerAway("the partner cannot be reached or did not answer as agreed", broken);
    }
  }
}
