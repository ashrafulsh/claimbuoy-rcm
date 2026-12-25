package io.claimbuoy.edge.domain;

import java.util.UUID;

public record SignedIn(String session, UUID tenant, UUID subject) {

  private static final UUID SYSTEM = UUID.fromString("00000000-0000-7000-8000-000000000001");

  public static SignedIn of(String session, String tenant, String subject) {
    return new SignedIn(
        session, tenant == null ? SYSTEM : UUID.fromString(tenant), UUID.fromString(subject));
  }

  public static SignedIn read(String kept) {
    String[] parts = kept.split(" ");
    return new SignedIn(parts[0], UUID.fromString(parts[1]), UUID.fromString(parts[2]));
  }

  public String kept() {
    return session + " " + tenant + " " + subject;
  }
}
