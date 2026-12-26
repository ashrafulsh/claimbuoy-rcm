package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.OutboundBatch;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.Reading;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FileStore {

  record Arrived(
      UUID id, UUID partner, String partnerFileId, String name, byte[] sha256, long size) {}

  record Outgoing(
      UUID partner,
      String name,
      byte[] sha256,
      byte[] content,
      String senderId,
      String receiverId,
      Integer controlNumber,
      Instant writtenAt,
      List<Reading.Set> sets) {

    @FunctionalInterface
    interface Writer {
      void write(OutputStream out) throws IOException;
    }

    static Outgoing of(
        Partner partner,
        String kind,
        int number,
        Instant now,
        List<Reading.Set> sets,
        Writer writer) {
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      try {
        writer.write(out);
      } catch (IOException impossible) {
        throw new UncheckedIOException(impossible);
      }
      return new Outgoing(
          partner, "%s-%09d.txt".formatted(kind, number), out.toByteArray(), number, now, sets);
    }

    Outgoing(
        Partner partner,
        String name,
        byte[] content,
        Integer number,
        Instant now,
        List<Reading.Set> sets) {
      this(
          partner.id(),
          name,
          StoredContent.sha256().digest(content),
          content,
          partner.details().senderId(),
          partner.details().receiverId(),
          number,
          now,
          sets);
    }
  }

  record Filter(RawFile.Direction direction, RawFile.State state, UUID partner) {}

  record Known(UUID id, String offer, String sha256, RawFile.Reason reason) {}

  record Interrupted(UUID id, boolean givenUp) {}

  record ShownInterchange(
      UUID id,
      String senderId,
      String receiverId,
      int controlNumber,
      LocalDate day,
      boolean accepted) {}

  record ShownSet(
      UUID interchange,
      int groupControl,
      String control,
      String type,
      String state,
      List<String> issues) {}

  record ShownAnswer(
      String kind,
      Integer aboutControlNumber,
      String aboutSet,
      String aboutClaim,
      boolean matched,
      String code,
      List<String> issues) {}

  record Contents(
      List<ShownInterchange> interchanges, List<ShownSet> sets, List<ShownAnswer> answers) {}

  void begin(UUID file);

  void chunk(UUID file, int number, byte[] clear);

  Optional<byte[]> chunk(UUID file, int number);

  Optional<UUID> arrive(Arrived file);

  void endArrival(UUID file);

  void discard(UUID file);

  void discardAbandoned(Instant before);

  UUID repeat(Arrived file);

  void refuseTooLarge(Arrived file);

  List<Known> known(UUID partner, List<String> offers);

  void confirmed(UUID id, Instant at);

  Optional<RawFile> find(UUID id);

  List<RawFile> before(Filter filter, UUID last, int most);

  Contents contents(UUID id);

  boolean step(UUID id, RawFile.State expected, RawFile.State next, UUID token, Duration lease);

  void stepBack(UUID id, UUID token);

  void end(UUID id, UUID token, RawFile.State state, RawFile.Reason reason, int issues);

  boolean release(UUID id, RawFile.Reason waived);

  boolean keep(RawFile file, Reading reading);

  List<UUID> prepare(List<Outgoing> files);

  void answered(UUID question);

  void settle(UUID file, OutboundBatch.State batch);

  UUID keepAnswer(
      UUID id, UUID partner, String name, byte[] content, Reading reading, RawFile.Reason trouble);

  List<UUID> waiting(UUID partner);

  List<Interrupted> interrupted(Instant before);

  long quarantinedBetween(Instant from, Instant until);
}
