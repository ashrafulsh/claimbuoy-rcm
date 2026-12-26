package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.PracticeAddressStore;
import io.claimbuoy.billing.domain.Patient.Address;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcPracticeAddressStore implements PracticeAddressStore {

  private final JdbcClient database;
  private final JsonMapper json;

  JdbcPracticeAddressStore(JdbcClient database, JsonMapper json) {
    this.database = database;
    this.json = json;
  }

  @Override
  public void keep(UUID practice, Address address) {
    database
        .sql("update practice set address = :address::jsonb where id = :id")
        .param("address", json.writeValueAsString(address))
        .param("id", practice)
        .update();
  }

  @Override
  public Optional<Address> of(UUID practice) {
    return database
        .sql("select address::text from practice where id = :id and address is not null")
        .param("id", practice)
        .query((row, number) -> json.readValue(row.getString(1), Address.class))
        .optional();
  }

  @Override
  public boolean isComplete(UUID practice) {
    return database
        .sql("select address is not null and tax_id_enc is not null from practice where id = :id")
        .param("id", practice)
        .query(Boolean.class)
        .single();
  }
}
