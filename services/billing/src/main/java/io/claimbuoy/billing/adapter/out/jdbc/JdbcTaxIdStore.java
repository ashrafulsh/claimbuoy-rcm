package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.TaxIdStore;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcTaxIdStore implements TaxIdStore {

  private final JdbcClient database;
  private final TaxIdReader reader;

  JdbcTaxIdStore(JdbcClient database, TaxIdReader reader) {
    this.database = database;
    this.reader = reader;
  }

  @Override
  public void keep(UUID practice, String taxId) {
    database
        .sql("update practice set tax_id_enc = :sealed where id = :id")
        .param("sealed", reader.seal(practice, taxId))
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
        .map(stored -> reader.open(practice, stored));
  }
}
