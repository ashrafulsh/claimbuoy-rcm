package io.claimbuoy.edi;

import io.claimbuoy.testkit.SignedTokens;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

record InquiryLine(int port, UUID payer) {

  static final String MEMBER = "ZZM0000001";

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  static String traceOf(UUID id) {
    return "CB" + id.toString().replace("-", "").substring(0, 18).toUpperCase(Locale.ROOT);
  }

  Map<String, Object> wish(UUID id) {
    Map<String, Object> wish = new HashMap<>();
    wish.put("checkId", id);
    wish.put("practiceId", UUID.randomUUID());
    wish.put("trace", traceOf(id));
    wish.put("payerId", payer);
    wish.put("payerName", "Zorblatt Mutual (DEMO)");
    wish.put("payerCode", "ZZPAY01");
    wish.put("providerName", "Quillfeather Family Practice");
    wish.put("npi", "9000000015");
    wish.put("memberId", MEMBER);
    wish.put(
        "subscriber",
        Map.of(
            "firstName", "Wobble", "lastName", "Testerson", "birthDate", "1980-02-29", "sex", "U"));
    wish.put("serviceType", "ZA");
    wish.put("onDate", "2026-12-26");
    return wish;
  }

  HttpResponse<String> ask(UUID tenant, Map<String, Object> wish) {
    return post("/internal/v1/eligibility", tenant, wish);
  }

  HttpResponse<String> askStatus(UUID tenant, Map<String, Object> wish) {
    return post("/internal/v1/status-inquiries", tenant, wish);
  }

  private HttpResponse<String> post(String path, UUID tenant, Map<String, Object> wish) {
    return send(
        tenant,
        request(path)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(JsonMapper.shared().writeValueAsString(wish))));
  }

  HttpResponse<String> words(UUID tenant, UUID check) {
    return send(tenant, request("/internal/v1/eligibility/" + check + "/words").GET());
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
  }

  private static HttpResponse<String> send(UUID tenant, HttpRequest.Builder request) {
    try {
      return HTTP.send(
          request
              .header("Authorization", "Bearer " + SignedTokens.LOCAL.service("billing"))
              .header("X-CB-Tenant", tenant.toString())
              .build(),
          BodyHandlers.ofString());
    } catch (IOException broken) {
      throw new IllegalStateException(broken);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }
}
