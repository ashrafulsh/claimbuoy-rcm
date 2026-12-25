package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.TaxIdStore;
import io.claimbuoy.platform.crypto.FieldCipher;
import io.claimbuoy.platform.crypto.SealedColumn;
import io.claimbuoy.platform.crypto.SensitiveStringConverter;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcTaxIdStore implements TaxIdStore {

  private final JdbcClient database;
  private final FieldCipher cipher;
  private final SealedColumn column;
  private final SensitiveStringConverter bytes = new SensitiveStringConverter();

  JdbcTaxIdStore(JdbcClient database, FieldCipher cipher, SealedColumn practiceTaxId) {
    this.database = database;
    this.cipher = cipher;
    this.column = practiceTaxId;
  }

  @Override
  public void keep(UUID practice, String taxId) {
    database
        .sql("update practice set tax_id_enc = :sealed where id = :id")
        .param("sealed", bytes.convertToDatabaseColumn(cipher.seal(column, practice, taxId)))
        .param("id", practice)
        .update();
  }

  @Override
  public Optional<String> of(UUID practice) {
    return database
        .sql("select tax_id_enc from practice where id = :id and tax_id_enc is not null")
        .param("id", practice)
        .query((row, number) -> row.getBytes(1))
        .optional()
        .map(stored -> cipher.open(column, practice, bytes.convertToEntityAttribute(stored)));
  }
}
