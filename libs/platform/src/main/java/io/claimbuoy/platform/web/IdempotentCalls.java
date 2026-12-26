package io.claimbuoy.platform.web;

import io.claimbuoy.platform.crypto.BlindIndex;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.servlet.ModelAndView;
import org.springframework.web.util.ContentCachingResponseWrapper;
import tools.jackson.databind.json.JsonMapper;

final class IdempotentCalls {

  interface Handling {
    ModelAndView run(HttpServletRequest request, HttpServletResponse response) throws Exception;
  }

  private record Earlier(byte[] requestHash, int status, String headers, String body) {}

  private static final String HEADER = "Idempotency-Key";
  private static final String REPLAYED = "Idempotency-Replayed";
  private static final Pattern KEY = Pattern.compile("[!-~]{1,64}");
  private static final int LARGEST_BODY = 1024 * 1024;
  private static final Duration KEPT = Duration.ofHours(48);
  private static final String[] HEADERS = {
    HttpHeaders.CONTENT_TYPE, HttpHeaders.LOCATION, HttpHeaders.ETAG
  };
  private static final JsonMapper JSON = JsonMapper.shared();

  private final JdbcClient database;
  private final PlatformTransactionManager transactions;
  private final Clock clock;
  private final Supplier<BlindIndex> index;

  IdempotentCalls(
      JdbcClient database,
      PlatformTransactionManager transactions,
      Clock clock,
      Supplier<BlindIndex> index) {
    this.database = database;
    this.transactions = transactions;
    this.clock = clock;
    this.index = index;
  }

  ModelAndView handle(HttpServletRequest request, HttpServletResponse response, Handling handling)
      throws Exception {
    String key = request.getHeader(HEADER);
    if (key == null || !KEY.matcher(key).matches()) {
      throw Problems.refusal(
          HttpStatus.BAD_REQUEST,
          "idempotency-key-missing",
          "Send the header Idempotency-Key with 1 to 64 letters, digits or signs and no space.");
    }
    byte[] body = request.getInputStream().readNBytes(LARGEST_BODY + 1);
    if (body.length > LARGEST_BODY) {
      throw Problems.refusal(
          HttpStatus.CONTENT_TOO_LARGE, "request-too-large", "This request is too large.");
    }
    ContentCachingResponseWrapper answer = new ContentCachingResponseWrapper(response);
    byte[] requestHash = sealed(hash(request, body));
    TransactionStatus transaction = transactions.getTransaction(new DefaultTransactionDefinition());
    ModelAndView result;
    try {
      result = once(key, requestHash, new ReplayedRequest(request, body), answer, handling);
      if (!isDone(answer)) {
        transaction.setRollbackOnly();
      }
    } catch (Throwable failure) {
      transactions.rollback(transaction);
      throw failure;
    }
    transactions.commit(transaction);
    answer.copyBodyToResponse();
    return result;
  }

  private ModelAndView once(
      String key,
      byte[] requestHash,
      HttpServletRequest request,
      ContentCachingResponseWrapper answer,
      Handling handling)
      throws Exception {
    TenantScope caller = TenantContext.require();
    if (!isAlone(caller, key)) {
      throw stillRunning();
    }
    Optional<Earlier> earlier = earlier(caller, key);
    if (earlier.isPresent()) {
      if (!Arrays.equals(earlier.get().requestHash(), requestHash)) {
        throw Problems.refusal(
            HttpStatus.UNPROCESSABLE_CONTENT,
            "idempotency-key-reused",
            "This Idempotency-Key was used for another request. Use a new one.");
      }
      replay(earlier.get(), answer);
      return null;
    }
    ModelAndView result = handling.run(request, answer);
    if (isDone(answer) && store(caller, key, requestHash, answer) == 0) {
      throw stillRunning();
    }
    return result;
  }

  private static boolean isDone(HttpServletResponse answer) {
    return HttpStatus.valueOf(answer.getStatus()).is2xxSuccessful();
  }

  private boolean isAlone(TenantScope caller, String key) {
    return database
        .sql("select pg_try_advisory_xact_lock(hashtextextended(:lock, 0))")
        .param("lock", caller.tenant() + " " + caller.actor() + " " + key)
        .query(Boolean.class)
        .single();
  }

  private Optional<Earlier> earlier(TenantScope caller, String key) {
    return database
        .sql(
            """
            select request_hash, response_code as status, response_headers::text as headers,
                   response_body as body
              from idempotency_key
             where tenant_id = :tenant and user_id = :actor and key = :key and expires_at > :now
            """)
        .param("tenant", caller.tenant())
        .param("actor", caller.actor())
        .param("key", key)
        .param("now", Timestamp.from(clock.instant()))
        .query(Earlier.class)
        .optional();
  }

  private int store(
      TenantScope caller, String key, byte[] requestHash, ContentCachingResponseWrapper answer) {
    Map<String, String> headers = new LinkedHashMap<>();
    for (String name : HEADERS) {
      String value = answer.getHeader(name);
      if (value != null) {
        headers.put(name, value);
      }
    }
    Instant now = clock.instant();
    return database
        .sql(
            """
            with gone as (
              delete from idempotency_key
               where (tenant_id, user_id, key) in (
                 select tenant_id, user_id, key from idempotency_key
                  where tenant_id = :tenant and expires_at <= :now
                    and (user_id, key) <> (:actor, :key)
                  order by expires_at limit 20
                  for update skip locked)
            )
            insert into idempotency_key as known
              (tenant_id, user_id, key, request_hash, response_code, response_headers,
               response_body, expires_at)
            values (:tenant, :actor, :key, :hash, :status, :headers::jsonb, :body, :end)
            on conflict (tenant_id, user_id, key) do update
               set request_hash = excluded.request_hash, response_code = excluded.response_code,
                   response_headers = excluded.response_headers,
                   response_body = excluded.response_body, expires_at = excluded.expires_at
             where known.expires_at <= :now
            """)
        .param("tenant", caller.tenant())
        .param("actor", caller.actor())
        .param("key", key)
        .param("hash", requestHash)
        .param("status", answer.getStatus())
        .param("headers", JSON.writeValueAsString(headers))
        .param("body", new String(answer.getContentAsByteArray(), StandardCharsets.UTF_8))
        .param("now", Timestamp.from(now))
        .param("end", Timestamp.from(now.plus(KEPT)))
        .update();
  }

  private static void replay(Earlier earlier, ContentCachingResponseWrapper answer)
      throws IOException {
    answer.setStatus(earlier.status());
    answer.setHeader(REPLAYED, "true");
    JSON.readTree(earlier.headers())
        .forEachEntry((name, value) -> answer.setHeader(name, value.asString()));
    answer.getOutputStream().write(earlier.body().getBytes(StandardCharsets.UTF_8));
  }

  private static ErrorResponseException stillRunning() {
    return Problems.refusal(
        HttpStatus.CONFLICT,
        "in-progress",
        "The same request is still running. Ask again in a moment.");
  }

  private byte[] sealed(byte[] hash) {
    return index.get().of("idempotency.request", HexFormat.of().formatHex(hash));
  }

  private static byte[] hash(HttpServletRequest request, byte[] body) {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      String target =
          request.getMethod() + " " + request.getRequestURI() + "?" + request.getQueryString();
      digest.update(target.getBytes(StandardCharsets.UTF_8));
      digest.update((byte) 0);
      return digest.digest(body);
    } catch (NoSuchAlgorithmException missing) {
      throw new IllegalStateException(missing);
    }
  }
}
