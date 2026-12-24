package io.claimbuoy.platform.crypto;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

@Converter
public final class SensitiveStringConverter implements AttributeConverter<SensitiveString, byte[]> {

  @Override
  public byte[] convertToDatabaseColumn(SensitiveString value) {
    return value == null ? null : value.sealed();
  }

  @Override
  public SensitiveString convertToEntityAttribute(byte[] stored) {
    return stored == null ? null : new SensitiveString(stored);
  }
}
