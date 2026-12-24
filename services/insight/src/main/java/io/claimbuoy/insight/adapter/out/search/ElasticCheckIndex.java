package io.claimbuoy.insight.adapter.out.search;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.BulkRequest;
import co.elastic.clients.elasticsearch.core.BulkResponse;
import io.claimbuoy.insight.application.CheckIndex;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class ElasticCheckIndex implements CheckIndex {

  private static final String INDEX = "cb-check";

  private final ElasticsearchClient search;

  ElasticCheckIndex(ElasticsearchClient search) {
    this.search = search;
  }

  @Override
  public void add(List<UUID> checkIds) {
    BulkRequest.Builder request = new BulkRequest.Builder().index(INDEX);
    for (UUID checkId : checkIds) {
      String id = checkId.toString();
      request.operations(
          operation -> operation.index(entry -> entry.id(id).document(Map.of("checkId", id))));
    }
    try {
      BulkResponse answer = search.bulk(request.build());
      if (answer.errors()) {
        throw new IllegalStateException("the search index refused a check");
      }
    } catch (IOException outage) {
      throw new UncheckedIOException(outage);
    }
  }
}
