package io.claimbuoy.insight.adapter.out.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import io.claimbuoy.insight.application.CheckIndex;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("slice")
class ElasticCheckIndex implements CheckIndex {

  private static final String INDEX = "cb-slice";

  private final ElasticsearchClient search;

  ElasticCheckIndex(ElasticsearchClient search) {
    this.search = search;
  }

  @Override
  public void add(UUID checkId) {
    String id = checkId.toString();
    try {
      search.index(entry -> entry.index(INDEX).id(id).document(Map.of("checkId", id)));
    } catch (IOException outage) {
      throw new UncheckedIOException(outage);
    }
  }
}
