package io.claimbuoy.platform.crypto;

import java.util.UUID;
import java.util.function.IntFunction;
import java.util.function.Supplier;

public final class FileCipher {

  private final String service;
  private final Supplier<DataKey> active;
  private final IntFunction<DataKey> ofVersion;

  FileCipher(String service, Supplier<DataKey> active, IntFunction<DataKey> ofVersion) {
    this.service = service;
    this.active = active;
    this.ofVersion = ofVersion;
  }

  public byte[] seal(UUID file, int number, byte[] clear) {
    return Envelope.seal(active.get(), place(file, number), clear);
  }

  public byte[] open(UUID file, int number, byte[] sealed) {
    return Envelope.open(ofVersion, place(file, number), sealed);
  }

  private String place(UUID file, int number) {
    return String.join("|", service, "file", file.toString(), String.valueOf(number));
  }
}
