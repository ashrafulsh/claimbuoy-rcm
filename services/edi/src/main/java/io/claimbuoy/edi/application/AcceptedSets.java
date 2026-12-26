package io.claimbuoy.edi.application;

import io.claimbuoy.x12.X12Event;
import io.claimbuoy.x12.X12Event.TransactionEnd;
import io.claimbuoy.x12.X12Event.TransactionStart;
import io.claimbuoy.x12.X12Reader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

final class AcceptedSets {

  private AcceptedSets() {}

  static <T extends X12Event> List<T> of(byte[] content, Class<T> kind) throws IOException {
    List<T> accepted = new ArrayList<>();
    List<T> ofTheSet = new ArrayList<>();
    new X12Reader()
        .read(
            new ByteArrayInputStream(content),
            event -> {
              if (event instanceof TransactionStart) {
                ofTheSet.clear();
              } else if (event instanceof TransactionEnd end) {
                if (end.accepted()) {
                  accepted.addAll(ofTheSet);
                }
              } else if (kind.isInstance(event)) {
                ofTheSet.add(kind.cast(event));
              }
            });
    return accepted;
  }
}
