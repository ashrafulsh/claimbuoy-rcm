package io.claimbuoy.edi.application;

import io.claimbuoy.edi.domain.Partner;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.UUID;

public interface Exchange {

  record Line(UUID partner, String address, String secret) {
    @Override
    public String toString() {
      return "Line[" + partner + "]";
    }
  }

  record Offer(String id, String name, String sha256) {}

  enum Standing {
    RECEIVED,
    RECEIVING,
    NOT_RECEIVED
  }

  record Receipt(Standing standing, String sha256) {}

  @FunctionalInterface
  interface Reader<T> {
    T read(InputStream content) throws IOException;
  }

  final class PartnerAway extends RuntimeException {
    public PartnerAway(String because, Throwable cause) {
      super(because, cause);
    }
  }

  final class PartnerRefused extends RuntimeException {
    private final int status;

    public PartnerRefused(int status) {
      super("the partner refused with " + status);
      this.status = status;
    }

    public int status() {
      return status;
    }
  }

  boolean mayBeCalled(String address);

  List<Offer> offers(Line line);

  void reach(Line line, Duration limit);

  <T> T fetch(Line line, String file, Reader<T> reader);

  void confirm(Line line, String file);

  Receipt send(
      Line line, String name, String sha256, long size, InputStream content, Duration longest);

  Receipt standing(Line line, int controlNumber);

  byte[] ask(Line line, byte[] question, boolean isRepeated);

  byte[] askFhir(Line line, String operation, byte[] question, boolean isRepeated);

  static Line line(Partner partner, String secret) {
    return new Line(partner.id(), partner.details().address(), secret);
  }
}
