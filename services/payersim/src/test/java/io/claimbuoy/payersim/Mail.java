package io.claimbuoy.payersim;

import static java.nio.charset.StandardCharsets.US_ASCII;

import io.claimbuoy.payersim.application.Signature;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Instant;

record Mail(int port, String partner) {

  private static final HttpClient CLIENT = HttpClient.newHttpClient();

  static byte[] claims(int controlNumber, String set) {
    return """
        ISA*00*          *00*          *ZZ*CLAIMBUOY      *ZZ*PAYERSIM       *261225*1015*^*00501*%09d*0*T*:~
        GS*HC*CLAIMBUOY*PAYERSIM*20261225*1015*3*X*005010X222A1~
        ST*837*%s*005010X222A1~
        SE*2*%s~
        GE*1*3~
        IEA*1*%09d~
        """
        .formatted(controlNumber, set, set, controlNumber)
        .getBytes(US_ASCII);
  }

  static byte[] oneClaim(int controlNumber) {
    return new String(claims(controlNumber, "0001"), US_ASCII)
        .replace(
            "SE*2*0001~",
            """
            HL*1**22*0~
            NM1*IL*1*TESTERSON*WOBBLE****MI*ZZM0000001~
            CLM*0123456789ABCDEFG*150***11:B:1*Y*A*Y*Y~
            SE*5*0001~""")
        .getBytes(US_ASCII);
  }

  HttpResponse<String> put(String name, byte[] body) {
    return send("PUT", "/in/" + name, body, Instant.now(), "");
  }

  HttpResponse<String> get(String path) {
    return send("GET", path, new byte[0], Instant.now(), "");
  }

  HttpResponse<String> post(String path) {
    return send("POST", path, new byte[0], Instant.now(), "");
  }

  HttpResponse<String> send(
      String method, String path, byte[] body, Instant time, String spoiledWith) {
    String whole = "/mailbox/" + partner + path;
    String stamp = String.valueOf(time.getEpochSecond());
    String secret = Signature.hmac(PayersimServices.KEY, partner);
    return plain(
        request(whole)
            .method(method, BodyPublishers.ofByteArray(body))
            .header("X-CB-Timestamp", stamp)
            .header(
                "X-CB-Signature",
                Signature.of(secret, stamp, method, whole, Signature.sha256(body)) + spoiledWith));
  }

  HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
  }

  HttpResponse<String> admin(String path, String body) {
    return plain(
        request("/sim/admin/" + partner + "/" + path)
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString(body)));
  }

  static HttpResponse<String> plain(HttpRequest.Builder request) {
    try {
      return CLIENT.send(request.build(), BodyHandlers.ofString());
    } catch (IOException broken) {
      throw new IllegalStateException(broken);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }
}
