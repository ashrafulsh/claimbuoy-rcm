package io.claimbuoy.platform.crypto;

import java.util.HexFormat;
import java.util.Optional;
import javax.crypto.spec.SecretKeySpec;

final class MasterKeyFile implements MasterKey {

  private static final int VERSION = 1;
  private static final int BYTES = 32;

  private final String file;
  private final Optional<DataKey> key;

  MasterKeyFile(String file, String content) {
    this.file = file;
    this.key = read(content);
  }

  boolean isThere() {
    return key.isPresent();
  }

  String wanted() {
    return "The secret file "
        + file
        + " is missing or is not 64 hexadecimal digits. Run scripts/secrets.sh init.";
  }

  @Override
  public byte[] wrap(byte[] clear, String place) {
    return Envelope.seal(key(), place, clear);
  }

  @Override
  public byte[] unwrap(byte[] wrapped, String place) {
    return Envelope.open(version -> key(), place, wrapped);
  }

  private DataKey key() {
    return key.orElseThrow(() -> new IllegalStateException(wanted()));
  }

  private static Optional<DataKey> read(String content) {
    if (!content.strip().matches("[0-9a-fA-F]{" + 2 * BYTES + "}")) {
      return Optional.empty();
    }
    byte[] secret = HexFormat.of().parseHex(content.strip());
    return Optional.of(new DataKey(VERSION, new SecretKeySpec(secret, "AES")));
  }
}
