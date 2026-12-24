package io.claimbuoy.insight;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.claimbuoy.platform.slice.SliceEvent;
import io.claimbuoy.platform.slice.SliceMessages;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest
@ActiveProfiles("slice")
@ContextConfiguration(initializers = InsightServices.class)
class SearchCheckIT {

  @Autowired private SliceMessages messages;
  @Autowired private ElasticsearchClient search;
  @Autowired private Events events;

  @Test
  void startedCheckIsIndexedAndAnswered() throws IOException {
    UUID id = new UUID(3, 3);
    SliceEvent answer = new SliceEvent(SliceEvent.Kind.SEARCH_ANSWERED, id);

    messages.publish(new SliceEvent(SliceEvent.Kind.STARTED, id));

    await().atMost(Duration.ofSeconds(30)).until(() -> events.received.contains(answer));
    search.indices().refresh(request -> request.index("cb-slice"));
    assertThat(search.count(query -> query.index("cb-slice")).count()).isEqualTo(1);
    assertThat(events.received).containsOnlyOnce(answer);
  }

  static class Events {

    private final SliceMessages messages;
    private final List<SliceEvent> received = new CopyOnWriteArrayList<>();

    Events(SliceMessages messages) {
      this.messages = messages;
    }

    @KafkaListener(topics = SliceMessages.TOPIC, groupId = "events")
    void receive(String message) {
      received.add(messages.read(message));
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class Listening {

    @Bean
    Events events(SliceMessages messages) {
      return new Events(messages);
    }
  }
}
