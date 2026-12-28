package io.claimbuoy.payersim.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface Mailbox {

  record Taken(UUID id, String name, int controlNumber, String sha256, Instant at) {}

  record Offered(UUID id, String name, long size, String sha256, Instant at) {}

  record Moved(
      String direction, String name, long size, long claims, Instant at, boolean confirmed) {}

  record Overview(boolean rejectsEnvelopes, long waitingAnswers, List<Moved> files) {}

  record Later(String kind, Instant due, String name, byte[] body) {}

  record Sent(String name, byte[] body) {}

  void open(String partner);

  int nextControlNumber();

  boolean rejectsEnvelopes(String partner);

  void rejectEnvelopes(String partner, boolean rejects);

  Optional<Taken> take(String partner, String name, String sender, int controlNumber, byte[] body);

  Optional<Taken> taken(String partner, String sender, int controlNumber);

  Optional<Taken> takenByNumber(String partner, int controlNumber);

  Optional<Taken> takenByName(String partner, String name);

  UUID answerLater(String partner, Later answer);

  void offer(String partner, String name, byte[] body);

  boolean offerLastAgain(String partner);

  Optional<Sent> lastSent(String partner);

  List<Offered> offered(String partner);

  Optional<byte[]> content(String partner, UUID id);

  boolean confirm(String partner, UUID id);

  int deliverDue(Instant now);

  int deliverNow(String partner);

  Overview overview(String partner);
}
