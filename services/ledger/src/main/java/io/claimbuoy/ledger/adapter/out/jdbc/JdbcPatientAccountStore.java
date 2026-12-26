package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.PatientAccount;
import io.claimbuoy.ledger.application.PatientAccountStore;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPatientAccountStore implements PatientAccountStore {

  private final JdbcTemplate database;

  JdbcPatientAccountStore(JdbcTemplate database) {
    this.database = database;
  }

  @Override
  public void keepNewest(List<PatientAccount> accounts) {
    UUID tenant = TenantContext.require().tenant();
    database.batchUpdate(
        """
        insert into patient_account (tenant_id, practice_id, patient_id, number, status, version)
        values (?, ?, ?, ?, ?, ?)
        on conflict (patient_id) do update set status = excluded.status, version = excluded.version
        where patient_account.version < excluded.version
        """,
        accounts.stream()
            .map(
                account ->
                    new Object[] {
                      tenant,
                      account.practiceId(),
                      account.patientId(),
                      account.number(),
                      account.status(),
                      account.version()
                    })
            .toList());
  }

  @Override
  public Map<UUID, UUID> idsOf(Collection<UUID> patients) {
    Map<UUID, UUID> ids = new HashMap<>();
    database.query(
        "select patient_id, id from patient_account where patient_id = any(?)",
        row -> {
          ids.put(row.getObject("patient_id", UUID.class), row.getObject("id", UUID.class));
        },
        (Object) patients.toArray(UUID[]::new));
    return ids;
  }
}
