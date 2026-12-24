package io.claimbuoy.edge;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.testkit.LocalService;
import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

final class Browser {

  static final String HOME = "http://localhost:" + LocalService.edgePort();
  static final String SESSION = "__Host-cb";

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final Pattern FORM = Pattern.compile("<form[^>]*action=\"([^\"]+)\"");

  final Map<String, Map<String, String>> cookies = new HashMap<>();

  record Page(URI address, HttpResponse<String> response) {

    int status() {
      return response.statusCode();
    }

    String header(String name) {
      return response.headers().firstValue(name).orElse("");
    }

    JsonNode json() {
      return JsonMapper.shared().readTree(response.body());
    }

    String problem() {
      return json().path("type").asString().replace("urn:claimbuoy:problem:", "");
    }

    URI form() {
      Matcher form = FORM.matcher(response.body());
      assertThat(form.find()).as("a form in %s", response.body()).isTrue();
      return address.resolve(form.group(1).replace("&amp;", "&"));
    }
  }

  Page get(String path, String... headers) {
    return send("GET", at(path), BodyPublishers.noBody(), headers);
  }

  Page write(String method, String path, String body) {
    return write(method, path, body, HOME, csrf());
  }

  Page write(String method, String path, String body, String origin, String csrf) {
    return send(
        method,
        at(path),
        BodyPublishers.ofString(body),
        "Content-Type",
        "application/json",
        "Origin",
        origin,
        "X-CB-CSRF",
        csrf);
  }

  String csrf() {
    return get("/auth/session").json().path("csrf").asString();
  }

  String session() {
    return cookies.getOrDefault(HOME, Map.of()).get(SESSION);
  }

  Page signIn(String username, String password) {
    return follow(enter(openForm("/auth/login"), username, password));
  }

  Page openForm(String path) {
    Page start = get(path);
    assertThat(start.status()).as(start.header("Location")).isEqualTo(302);
    return send("GET", start.address().resolve(start.header("Location")), BodyPublishers.noBody());
  }

  Page enter(Page form, String username, String password) {
    return fill(form, Map.of("username", username, "password", password));
  }

  Page fill(Page form, Map<String, String> values) {
    String body =
        values.entrySet().stream()
            .map(value -> value.getKey() + "=" + encoded(value.getValue()))
            .collect(Collectors.joining("&"));
    return post(form.form(), body);
  }

  Page fillAt(String path, String body) {
    return post(at(path), body);
  }

  private Page post(URI address, String body) {
    return send(
        "POST",
        address,
        BodyPublishers.ofString(body),
        "Content-Type",
        "application/x-www-form-urlencoded");
  }

  Page follow(Page answer) {
    return send(
        "GET", answer.address().resolve(answer.header("Location")), BodyPublishers.noBody());
  }

  Page send(String method, URI address, BodyPublisher body, String... headers) {
    Map<String, String> jar =
        cookies.computeIfAbsent(
            address.getScheme() + "://" + address.getAuthority(), site -> new HashMap<>());
    HttpRequest.Builder request = HttpRequest.newBuilder(address).method(method, body);
    if (headers.length > 0) {
      request.headers(headers);
    }
    if (!jar.isEmpty()) {
      request.header(
          "Cookie",
          jar.entrySet().stream()
              .map(cookie -> cookie.getKey() + "=" + cookie.getValue())
              .collect(Collectors.joining("; ")));
    }
    try {
      HttpResponse<String> response = HTTP.send(request.build(), BodyHandlers.ofString());
      response.headers().allValues("Set-Cookie").stream()
          .flatMap(line -> HttpCookie.parse(line).stream())
          .forEach(
              cookie -> {
                if (cookie.getMaxAge() == 0) {
                  jar.remove(cookie.getName());
                } else {
                  jar.put(cookie.getName(), cookie.getValue());
                }
              });
      return new Page(address, response);
    } catch (IOException failure) {
      throw new IllegalStateException(failure);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }

  private static URI at(String path) {
    return URI.create(HOME + path);
  }

  private static String encoded(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }
}
