package io.claimbuoy.platform.tenancy;

import io.claimbuoy.platform.Contracts;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class TenantTables {

  private static final String HISTORY = "flyway_schema_history";

  private final JdbcClient database;
  private final List<String> tenantless;

  public TenantTables(JdbcClient database, String service) {
    this.database = database;
    List<Map<String, String>> listed =
        Contracts.<Map<String, List<Map<String, String>>>>read("tenantless-tables.yaml")
            .getOrDefault(service, List.of());
    this.tenantless = listed.stream().map(entry -> entry.get("table")).toList();
  }

  public List<String> ofTenants() {
    return database
        .sql(
            """
            select c.relname
              from pg_class c
             where c.relnamespace = 'public'::regnamespace
               and c.relkind in ('r', 'p')
               and not c.relispartition
               and c.relname <> :history
               and c.relname <> all (:tenantless)
             order by c.relname
            """)
        .param("history", HISTORY)
        .param("tenantless", tenantless.toArray(String[]::new))
        .query(String.class)
        .list();
  }

  public List<String> unprotected() {
    return database
        .sql(
            """
            select c.relname
              from pg_class c
             where c.relnamespace = 'public'::regnamespace
               and c.relkind in ('r', 'p')
               and c.relname <> :history
               and c.relname <> all (:tenantless)
               and case when c.relispartition
                     then has_table_privilege(c.oid, 'select, insert, update, delete, truncate')
                     else not (
                       c.relrowsecurity
                       and c.relforcerowsecurity
                       and pg_get_userbyid(c.relowner) <> current_user
                       and exists (
                         select from pg_attribute a
                          where a.attrelid = c.oid and a.attname = 'tenant_id'
                            and a.attnotnull and not a.attisdropped)
                       and exists (
                         select from pg_policy p
                          where p.polrelid = c.oid and p.polpermissive
                            and p.polcmd = '*' and 0 = any (p.polroles))
                       and not exists (
                         select from pg_policy p
                          where p.polrelid = c.oid and p.polpermissive
                            and exists (
                              select from unnest(p.polroles) as given(role)
                               where case when role = 0 then true else pg_has_role(role, 'member') end)
                            and pg_get_expr(p.polqual, p.polrelid) is distinct from
                              '(tenant_id = (NULLIF(current_setting(''app.tenant_id''::text, true), ''''::text))::uuid)')
                       and (
                         not exists (
                           select from pg_attribute a
                            where a.attrelid = c.oid and a.attname = 'practice_id'
                              and not a.attisdropped)
                         or exists (
                           select from pg_policy p
                            where p.polrelid = c.oid and not p.polpermissive
                              and p.polcmd = '*' and 0 = any (p.polroles)
                              and pg_get_expr(p.polqual, p.polrelid) like '%app.practice_scope%'))
                     )
                   end
             order by c.relname
            """)
        .param("history", HISTORY)
        .param("tenantless", tenantless.toArray(String[]::new))
        .query(String.class)
        .list();
  }

  void check() {
    List<String> open = unprotected();
    if (!open.isEmpty()) {
      throw new IllegalStateException(
          "tables without a tenant policy, not in contracts/tenantless-tables.yaml: " + open);
    }
  }
}
