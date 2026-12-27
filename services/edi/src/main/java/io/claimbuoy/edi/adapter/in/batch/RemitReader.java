package io.claimbuoy.edi.adapter.in.batch;

import io.claimbuoy.edi.application.RemitItem;
import io.claimbuoy.edi.application.RemitItems;
import java.io.IOException;
import java.util.function.Supplier;
import org.springframework.batch.infrastructure.item.support.AbstractItemCountingItemStreamItemReader;

final class RemitReader extends AbstractItemCountingItemStreamItemReader<RemitItem> {

  private final Supplier<RemitItems> source;
  private RemitItems items;

  RemitReader(Supplier<RemitItems> source) {
    this.source = source;
    setName("remittances");
  }

  @Override
  protected void doOpen() {
    items = source.get();
  }

  @Override
  protected RemitItem doRead() throws IOException {
    return items.next();
  }

  @Override
  protected void doClose() throws IOException {
    if (items != null) {
      items.close();
    }
  }
}
