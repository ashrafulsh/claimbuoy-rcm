package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.AdjustmentRoleStore;
import io.claimbuoy.billing.domain.AdjustmentGroup;
import io.claimbuoy.billing.domain.AdjustmentRole;
import io.claimbuoy.billing.domain.AdjustmentRole.Mapping;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcAdjustmentRoleStore implements AdjustmentRoleStore {

  private static final String COLUMNS =
      """
      id, payer_id, (select name from payer where payer.id = payer_id) as payer_name,
      group_code as "group", reason_code, role, version
      """;

  private final JdbcClient database;

  JdbcAdjustmentRoleStore(JdbcClient database) {
    this.database = database;
  }

  @Override
  public Mapping add(UUID payer, AdjustmentGroup group, String reason, AdjustmentRole role) {
    try {
      return database
          .sql(
              """
              insert into adjustment_role_map
                (tenant_id, payer_id, group_code, reason_code, role, created_by)
              values (:tenant, :payer, :group, :reason, :role, :actor)
              returning\s"""
                  + COLUMNS)
          .param("tenant", TenantContext.require().tenant())
          .param("payer", payer)
          .param("group", group.name())
          .param("reason", reason)
          .param("role", role.name())
          .param("actor", TenantContext.require().actor())
          .query(Mapping.class)
          .single();
    } catch (DuplicateKeyException taken) {
      String detail = "This reason has a meaning for this payer and group.";
      throw Problems.faults(
          "reason-taken", detail, List.of(new Problems.Fault("#/reasonCode", detail)));
    }
  }

  @Override
  public Optional<Mapping> find(UUID id) {
    return database
        .sql("select " + COLUMNS + " from adjustment_role_map where id = :id")
        .param("id", id)
        .query(Mapping.class)
        .optional();
  }

  @Override
  public Mapping save(Mapping changed) {
    return database
        .sql(
            """
            update adjustment_role_map set role = :role, version = version + 1
             where id = :id and version = :version
            returning\s"""
                + COLUMNS)
        .param("role", changed.role().name())
        .param("id", changed.id())
        .param("version", changed.version())
        .query(Mapping.class)
        .optional()
        .orElseThrow(() -> new OptimisticLockingFailureException("the meaning was changed"));
  }

  @Override
  public List<Mapping> after(String position, int most) {
    return database
        .sql(
            "select "
                + COLUMNS
                + """
                   from adjustment_role_map
                  where (rpad(reason_code, 5) || id) collate "C" > :after
                  order by (rpad(reason_code, 5) || id) collate "C" limit :most
                """)
        .param("after", position)
        .param("most", most)
        .query(Mapping.class)
        .list();
  }
}
