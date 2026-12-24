package io.claimbuoy.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ContextConfiguration(initializers = InsightServices.class)
class SearchCheckIT {

  private static final String TOPIC = "cb.platform.check.v1";

  @Autowired private Outbox outbox;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private ElasticsearchClient search;

  @Test
  void startedChecksAreIndexedAndAnswered() throws IOException {
    List<UUID> ids = Stream.generate(UUID::randomUUID).limit(3).toList();

    inside(
        () -> {
          outbox.publish(
              ids.stream()
                  .map(
                      id ->
                          new Message(TOPIC, "SystemCheckStarted", id, null, Map.of("checkId", id)))
                  .toList());
          return true;
        });

    await().atMost(Duration.ofSeconds(30)).until(() -> answers().size() == ids.size());
    assertThat(answers()).containsExactlyInAnyOrderElementsOf(ids);
    search.indices().refresh(request -> request.index("cb-check"));
    assertThat(search.count(query -> query.index("cb-check")).count()).isEqualTo(3);
  }

  private List<UUID> answers() {
    return inside(
        () ->
            database
                .sql(
                    """
                    select (payload -> 'payload' ->> 'checkId')::uuid from outbox
                     where type = 'SystemCheckAnswered'
                       and payload -> 'payload' ->> 'part' = 'SEARCH'
                    """)
                .query(UUID.class)
                .list());
  }

  private <T> T inside(Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(
        TenantScope.system(null),
        () -> new TransactionTemplate(transactions).execute(status -> work.get()));
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Topics {

    @Bean
    NewTopic checks() {
      return new NewTopic(TOPIC, 6, (short) 1);
    }
  }
}
