package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.platform.crypto.FieldCipher;
import io.claimbuoy.platform.crypto.SealedColumn;
import io.claimbuoy.platform.crypto.SensitiveStringConverter;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class TaxIdReader {

  private final FieldCipher cipher;
  private final SealedColumn column;
  private final SensitiveStringConverter bytes = new SensitiveStringConverter();

  TaxIdReader(FieldCipher cipher, SealedColumn practiceTaxId) {
    this.cipher = cipher;
    this.column = practiceTaxId;
  }

  byte[] seal(UUID practice, String taxId) {
    return bytes.convertToDatabaseColumn(cipher.seal(column, practice, taxId));
  }

  String open(UUID practice, byte[] stored) {
    return stored == null
        ? null
        : cipher.open(column, practice, bytes.convertToEntityAttribute(stored));
  }
}
