package io.claimbuoy.edi;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.Exchange;
import io.claimbuoy.edi.application.FileMetrics;
import io.claimbuoy.edi.application.FileStore;
import io.claimbuoy.edi.application.Outbound;
import io.claimbuoy.edi.application.OutboundEvents;
import io.claimbuoy.edi.application.OutboundStore;
import io.claimbuoy.edi.application.PartnerStore;
import io.claimbuoy.edi.application.SubmissionContents;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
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
import org.awaitility.Awaitility;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.core.env.Environment;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

@TestComponent
class BatchLine {

  static final class Killed extends Error {
    Killed() {
      super("the worker died");
    }
  }

  enum Step {
    FILLED("prepared", false),
    PREPARED("putting", false),
    MARKED("send", false),
    PUT("send", true);

    private final String method;
    private final boolean isAfter;

    Step(String method, boolean isAfter) {
      this.method = method;
      this.isAfter = isAfter;
    }
  }

  private static final HttpClient HTTP = HttpClient.newHttpClient();

  private final Desk desk;
  private final JdbcClient database;
  private final Outbound outbound;
  private final OutboundStore store;
  private final PartnerStore partners;
  private final FileStore files;
  private final Exchange exchange;
  private final SubmissionContents contents;
  private final OutboundEvents events;
  private final FileMetrics metrics;
  private final TransactionTemplate transaction;
  private final Outbox outbox;
  private final MovedClock clock;
  private final Environment environment;

  BatchLine(
      Desk desk,
      JdbcClient database,
      Outbound outbound,
      OutboundStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      SubmissionContents contents,
      OutboundEvents events,
      FileMetrics metrics,
      TransactionTemplate transaction,
      Outbox outbox,
      MovedClock clock,
      Environment environment) {
    this.desk = desk;
    this.database = database;
    this.outbound = outbound;
    this.store = store;
    this.partners = partners;
    this.files = files;
    this.exchange = exchange;
    this.contents = contents;
    this.events = events;
    this.metrics = metrics;
    this.transaction = transaction;
    this.outbox = outbox;
    this.clock = clock;
    this.environment = environment;
  }

  Outbound workerThat(Step step, Runnable happens) {
    return new Outbound(
        meddling(OutboundStore.class, store, step, happens),
        partners,
        files,
        meddling(Exchange.class, exchange, step, happens),
        contents,
        events,
        metrics,
        transaction,
        new Outbound.Desk("CLAIM DESK", "5555550100"),
        clock);
  }

  Outbound workerThatDies(Step step) {
    return workerThat(
        step,
        () -> {
          throw new Killed();
        });
  }

  private static <T> T meddling(Class<T> type, T target, Step step, Runnable happens) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (proxy, method, arguments) -> {
              boolean isHere = method.getName().equals(step.method);
              if (isHere && !step.isAfter) {
                happens.run();
              }
              Object result;
              try {
                result = method.invoke(target, arguments);
              } catch (InvocationTargetException failed) {
                throw failed.getCause();
              }
              if (isHere && step.isAfter) {
                happens.run();
              }
              return result;
            }));
  }

  void send(Office office, UUID payer, SentClaims batch) {
    send(outbound, office, payer, batch);
  }

  void send(Outbound worker, Office office, UUID payer, SentClaims batch) {
    Desk.inside(
        office.tenant(),
        () -> {
          worker.send(batch.batch(), batch.practice(), payer);
          return null;
        });
  }

  void queue(Office office, UUID payer, SentClaims batch) {
    desk.read(
        office,
        () -> {
          outbox.enqueue(
              List.of(
                  new Message(
                      "cb.edi.send-batch",
                      "SendBatch",
                      batch.batch(),
                      batch.practice(),
                      Map.of(
                          "batchId",
                          batch.batch(),
                          "practiceId",
                          batch.practice(),
                          "payerId",
                          payer))));
          return null;
        });
  }

  void watch(Office office) {
    Desk.inside(
        office.tenant(),
        () -> {
          outbound.begin();
          return null;
        });
  }

  Map<String, Object> row(Office office, SentClaims batch) {
    return desk.read(
        office,
        () ->
            database
                .sql("select * from outbound_batch where id = ?")
                .param(batch.batch())
                .query()
                .singleRow());
  }

  String state(Office office, SentClaims batch) {
    return (String) row(office, batch).get("state");
  }

  void until(Office office, SentClaims batch, String state) {
    Awaitility.await()
        .atMost(Duration.ofSeconds(30))
        .ignoreException(EmptyResultDataAccessException.class)
        .untilAsserted(
            () ->
                org.assertj.core.api.Assertions.assertThat(row(office, batch))
                    .containsEntry("state", state));
  }

  List<String> told(Office office) {
    return desk.read(
        office,
        () ->
            database
                .sql(
                    "select payload::text from outbox where destination = 'cb.edi.answer.v1' order by seq")
                .query(String.class)
                .list());
  }

  HttpResponse<String> press(UUID tenant, SentClaims batch, String button) {
    return call(tenant, "POST", "/" + batch.batch() + "/" + button, true);
  }

  HttpResponse<String> call(UUID tenant, String method, String path, boolean allPractices) {
    HttpRequest request =
        HttpRequest.newBuilder(
                URI.create(
                    "http://127.0.0.1:"
                        + environment.getRequiredProperty("local.server.port")
                        + "/api/edi/v1/outbound-batches"
                        + path))
            .header(
                "Authorization",
                "Bearer "
                    + SignedTokens.LOCAL.person(tenant, UUID.randomUUID(), allPractices, "BILLER"))
            .header("Content-Type", "application/json")
            .method(
                method,
                method.equals("GET")
                    ? BodyPublishers.noBody()
                    : BodyPublishers.ofString("{\"reason\": \"I am sure\"}"))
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
