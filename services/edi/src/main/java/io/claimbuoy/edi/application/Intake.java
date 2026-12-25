package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.Offer;
import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.FileStore.Arrived;
import io.claimbuoy.edi.domain.FileId;
import io.claimbuoy.edi.domain.FileName;
import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.messaging.Message;
import io.claimbuoy.platform.messaging.Outbox;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "the row of the file is the record, and a person who sends one has an entry")
public class Intake {

  public static final long LARGEST = 50L * 1024 * 1024;

  private static final int CHUNK = 1024 * 1024;

  private final FileStore store;
  private final Outbox outbox;
  private final FileMetrics metrics;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public Intake(
      FileStore store,
      Outbox outbox,
      FileMetrics metrics,
      TransactionTemplate transaction,
      Clock clock) {
    this.store = store;
    this.outbox = outbox;
    this.metrics = metrics;
    this.transaction = transaction;
    this.clock = clock;
  }

  Optional<UUID> take(UUID partner, Offer offer, InputStream content) {
    return take(partner, offer.id(), offer.name(), offer.sha256(), content, file -> {});
  }

  Optional<UUID> take(UUID partner, String name, InputStream content, Consumer<UUID> alongside) {
    return take(partner, null, name, null, content, alongside);
  }

  private Optional<UUID> take(
      UUID partner,
      String offer,
      String name,
      String announced,
      InputStream content,
      Consumer<UUID> alongside) {
    UUID id = FileId.at(clock.instant());
    transaction.executeWithoutResult(status -> store.begin(id));
    try {
      Arrived file =
          receive(new Arrived(id, partner, offer, FileName.shown(name), null, 0), content);
      if (file.size() > LARGEST) {
        discard(id);
        return Optional.empty();
      }
      if (announced != null && !announced.equals(HexFormat.of().formatHex(file.sha256()))) {
        throw new PartnerAway("the partner sent other bytes than it had announced", null);
      }
      return transaction.execute(
          status -> {
            Optional<UUID> taken = keep(file);
            taken.ifPresent(alongside);
            return taken;
          });
    } catch (RuntimeException broken) {
      giveUp(id, broken);
      throw broken;
    }
  }

  private Arrived receive(Arrived file, InputStream content) {
    MessageDigest digest = StoredContent.sha256();
    long size = 0;
    int number = 0;
    try {
      byte[] chunk = content.readNBytes(CHUNK);
      while (chunk.length > 0 && size <= LARGEST) {
        digest.update(chunk);
        size += chunk.length;
        store(file.id(), number++, chunk);
        chunk = content.readNBytes(CHUNK);
      }
    } catch (IOException broken) {
      throw new UncheckedIOException(broken);
    }
    return new Arrived(
        file.id(), file.partner(), file.partnerFileId(), file.name(), digest.digest(), size);
  }

  private void store(UUID file, int number, byte[] chunk) {
    transaction.executeWithoutResult(status -> store.chunk(file, number, chunk));
  }

  private void discard(UUID file) {
    transaction.executeWithoutResult(status -> store.discard(file));
  }

  private void giveUp(UUID file, RuntimeException broken) {
    try {
      discard(file);
    } catch (RuntimeException alsoBroken) {
      broken.addSuppressed(alsoBroken);
    }
  }

  private Optional<UUID> keep(Arrived file) {
    if (store.arrive(file).isPresent()) {
      store.endArrival(file.id());
      metrics.count("IN", "RECEIVED");
      process(file.id());
      return Optional.of(file.id());
    }
    Optional<UUID> offered =
        file.partnerFileId() == null
            ? Optional.empty()
            : store.known(file.partner(), List.of(file.partnerFileId())).stream()
                .filter(one -> one.sha256().equals(HexFormat.of().formatHex(file.sha256())))
                .map(FileStore.Known::id)
                .findFirst();
    if (offered.isPresent()) {
      store.discard(file.id());
      return offered;
    }
    metrics.count("IN", "DUPLICATE_FILE");
    return Optional.of(store.repeat(file));
  }

  void process(UUID file) {
    outbox.enqueue(
        List.of(
            new Message(
                "cb.edi.process-file", "ProcessFile", file, null, Map.of("rawFileId", file))));
  }
}
