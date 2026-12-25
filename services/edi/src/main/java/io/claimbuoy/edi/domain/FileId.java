package io.claimbuoy.edi.domain;

import java.time.Instant;
import java.util.UUID;

public final class FileId {

  private static final long VERSION = 0x7000L;
  private static final long CHANCE = 0xFFFL;

  private FileId() {}

  public static UUID at(Instant now) {
    UUID chance = UUID.randomUUID();
    return new UUID(
        now.toEpochMilli() << 16 | VERSION | chance.getMostSignificantBits() & CHANCE,
        chance.getLeastSignificantBits());
  }
}
