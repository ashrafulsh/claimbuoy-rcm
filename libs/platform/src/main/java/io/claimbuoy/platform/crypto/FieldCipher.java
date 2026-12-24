package io.claimbuoy.platform.crypto;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.util.UUID;
import java.util.function.IntFunction;
import java.util.function.Supplier;

public final class FieldCipher {

  private final String service;
  private final Supplier<DataKey> active;
  private final IntFunction<DataKey> ofVersion;

  FieldCipher(String service, Supplier<DataKey> active, IntFunction<DataKey> ofVersion) {
    this.service = service;
    this.active = active;
    this.ofVersion = ofVersion;
  }

  public SensitiveString seal(SealedColumn column, UUID row, String clear) {
    return new SensitiveString(
        Envelope.seal(active.get(), column.place(service, row), clear.getBytes(UTF_8)));
  }

  public String open(SealedColumn column, UUID row, SensitiveString value) {
    return new String(Envelope.open(ofVersion, column.place(service, row), value.sealed()), UTF_8);
  }
}
