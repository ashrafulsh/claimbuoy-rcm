package io.claimbuoy.platform.crypto;

import io.claimbuoy.platform.tenancy.TenantContext;
import java.security.PublicKey;
import java.util.Map;
import java.util.Optional;

public final class TransitDesk {

  private final TenantKeys keys;
  private final Map<String, PublicKey> readers;

  TransitDesk(TenantKeys keys, Map<String, PublicKey> readers) {
    this.keys = keys;
    this.readers = Map.copyOf(readers);
  }

  public Optional<byte[]> wrapped(int version, String reader) {
    PublicKey known = readers.get(reader);
    if (known == null) {
      throw new IllegalArgumentException(reader + " has no public key here");
    }
    return keys.find(KeyPurpose.TRANSIT, version)
        .map(key -> KeyWrap.wrap(known, TenantContext.require().tenant(), key));
  }
}
