package io.claimbuoy.billing;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

record Api(int port, String token) {

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  record Answer(int status, JsonNode body, HttpResponse<String> response) {

    String problem() {
      return body.path("type").asString().replace("urn:claimbuoy:problem:", "");
    }

    String tag() {
      return response.headers().firstValue("ETag").orElseThrow();
    }

    UUID id() {
      return UUID.fromString(body.path("id").asString());
    }
  }

  Api as(String other) {
    return new Api(port, other);
  }

  Answer get(String path) {
    return send("GET", path, "");
  }

  Answer post(String path, Object body) {
    return send("POST", path, body, "Idempotency-Key", UUID.randomUUID().toString());
  }

  Answer upload(String path, String csv) {
    return sendAs("text/csv", "POST", path, csv);
  }

  Answer send(String method, String path, Object body, String... headers) {
    return sendAs("application/json", method, path, body, headers);
  }

  private Answer sendAs(String type, String method, String path, Object body, String... headers) {
    HttpRequest.Builder request =
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", type)
            .method(
                method,
                HttpRequest.BodyPublishers.ofString(
                    body instanceof String text
                        ? text
                        : JsonMapper.shared().writeValueAsString(body)));
    if (headers.length > 0) {
      request.headers(headers);
    }
    try {
      HttpResponse<String> response =
          HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
      return new Answer(
          response.statusCode(),
          JsonMapper.shared().readTree(response.body().isEmpty() ? "{}" : response.body()),
          response);
    } catch (IOException failure) {
      throw new IllegalStateException(failure);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }

  static <T> List<T> together(int times, Callable<T> call) {
    try (ExecutorService threads = Executors.newFixedThreadPool(times)) {
      List<Future<T>> running =
          threads.invokeAll(Stream.generate(() -> call).limit(times).toList());
      return running.stream().map(Api::result).toList();
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }

  private static <T> T result(Future<T> future) {
    try {
      return future.get();
    } catch (ExecutionException | InterruptedException failure) {
      throw new IllegalStateException(failure);
    }
  }
}
