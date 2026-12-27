package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.RemitStore;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.SignedTokens;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@TestComponent
class RemitLine {

  static final class PowerCut extends RuntimeException {
    PowerCut() {
      super("the power is cut");
    }
  }

  @TestComponent
  static class Breaker implements BeanPostProcessor {

    private final Map<String, AtomicInteger> before = new ConcurrentHashMap<>();

    void cutAt(String step, int time) {
      before.put(step, new AtomicInteger(time));
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
      return bean instanceof RemitStore store
          ? Proxy.newProxyInstance(
              RemitStore.class.getClassLoader(),
              new Class<?>[] {RemitStore.class},
              (proxy, method, arguments) -> {
                AtomicInteger left = before.get(method.getName());
                if (left != null && left.decrementAndGet() == 0) {
                  throw new PowerCut();
                }
                try {
                  return method.invoke(store, arguments);
                } catch (InvocationTargetException failed) {
                  throw failed.getCause();
                }
              })
          : bean;
    }
  }

  record Clinic(Office office, UUID payer, UUID practice) {}

  private static final HttpClient HTTP = HttpClient.newHttpClient();
  private static final String BECAUSE = "{\"reason\":\"The payer said so on the phone\"}";

  private final Desk desk;
  private final JdbcClient database;
  private final Environment environment;

  RemitLine(Desk desk, JdbcClient database, Environment environment) {
    this.desk = desk;
    this.database = database;
    this.environment = environment;
  }

  Clinic open() {
    UUID payer = UUID.randomUUID();
    Office office = desk.openFor(payer);
    return new Clinic(office, payer, practice(office, RemitFile.PAYEE));
  }

  UUID practice(Office office, String npi) {
    UUID practice = UUID.randomUUID();
    desk.read(
        office,
        () ->
            database
                .sql(
                    """
                    insert into practice_ref
                      (practice_id, tenant_id, code, name, npi, time_zone, version)
                    values (?, ?, ?, 'Quillfeather', ?, 'America/New_York', 1)
                    """)
                .params(practice, office.tenant(), practice.toString().substring(0, 8), npi)
                .update());
    return practice;
  }

  UUID given(Clinic clinic, byte[] content) {
    UUID file = desk.received(clinic.office(), content);
    desk.process(clinic.office(), file);
    return file;
  }

  UUID read(Clinic clinic, byte[] content) {
    UUID file = given(clinic, content);
    assertThat(rows(clinic, "select state from raw_file where id = ?", file))
        .extracting(row -> row.get("state"))
        .containsExactly("PROCESSED");
    untilSettled(clinic, file);
    return file;
  }

  void untilSettled(Clinic clinic, UUID file) {
    Awaitility.await()
        .atMost(Duration.ofSeconds(30))
        .pollInterval(Duration.ofMillis(50))
        .until(
            () ->
                desk.read(
                    clinic.office(),
                    () ->
                        database
                            .sql(
                                """
                                select count(*) > 0
                                       and bool_and(state not in ('READING', 'CHECKED'))
                                       and exists (select from batch_job_execution_params params
                                                     join batch_job_execution using (job_execution_id)
                                                    where parameter_value = :file
                                                      and status = 'COMPLETED')
                                  from remittance where raw_file_id = cast(:file as uuid)
                                """)
                            .param("file", file.toString())
                            .query(Boolean.class)
                            .single()));
  }

  List<Map<String, Object>> rows(Clinic clinic, String sql, Object... values) {
    return desk.read(clinic.office(), () -> database.sql(sql).params(values).query().listOfRows());
  }

  void change(String sql) {
    database.sql(sql).update();
  }

  Map<String, Object> remittance(Clinic clinic) {
    return rows(clinic, "select * from remittance order by id desc limit 1").getFirst();
  }

  List<String> states(Clinic clinic) {
    return rows(clinic, "select state from remittance order by id").stream()
        .map(row -> row.get("state").toString())
        .toList();
  }

  List<String> issues(Clinic clinic) {
    return rows(
            clinic,
            """
            select concat_ws(' ', issue.level, issue.line_no, issue.code, issue.expected_cents,
                             issue.found_cents) as text
              from remit_issue issue left join remit_claim claim on claim.id = remit_claim_id
              join remittance on remittance.id = issue.remittance_id
             order by remittance.id, claim.position nulls last, issue.line_no nulls last, issue.id
            """)
        .stream()
        .map(row -> row.get("text").toString())
        .toList();
  }

  List<JsonNode> told(Clinic clinic) {
    List<String> events =
        rows(
                clinic,
                """
                select payload::text as text, msg_key from outbox
                 where destination = 'cb.edi.remittance.v1' order by seq
                """)
            .stream()
            .map(row -> row.get("text").toString())
            .toList();
    assertThat(events)
        .allSatisfy(one -> assertThat(EventContract.faults("cb.edi.remittance.v1", one)).isEmpty());
    return events.stream().map(JsonMapper.shared()::readTree).toList();
  }

  static List<String> types(List<JsonNode> events) {
    return events.stream().map(one -> one.path("eventType").asString()).toList();
  }

  HttpResponse<String> press(Clinic clinic, UUID remittance, String button) {
    return call(clinic, "POST", "/" + remittance + "/" + button, BECAUSE, "POSTER");
  }

  HttpResponse<String> call(
      Clinic clinic, String method, String path, String body, String... roles) {
    return call(
        method,
        path,
        body,
        SignedTokens.LOCAL.person(clinic.office().tenant(), UUID.randomUUID(), roles));
  }

  HttpResponse<String> call(String method, String path, String body, String token) {
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://127.0.0.1:"
                        + environment.getRequiredProperty("local.server.port")
                        + "/api/edi/v1/remittances"
                        + path))
            .header("Authorization", "Bearer " + token)
            .header("Content-Type", "application/json")
            .method(method, body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body))
            .build();
    try {
      return HTTP.send(request, BodyHandlers.ofString());
    } catch (IOException broken) {
      throw new IllegalStateException(broken);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(stopped);
    }
  }
}
