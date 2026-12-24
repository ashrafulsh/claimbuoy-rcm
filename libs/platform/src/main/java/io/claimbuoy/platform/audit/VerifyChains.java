package io.claimbuoy.platform.audit;

import static java.util.stream.Collectors.groupingBy;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

final class VerifyChains {

  static final List<String> SERVICES = List.of("billing", "edi", "ledger", "insight");

  private final Function<String, DataSource> databases;
  private final Anchors anchors;
  private final PrintStream out;

  VerifyChains(Function<String, DataSource> databases, Anchors anchors, PrintStream out) {
    this.databases = databases;
    this.anchors = anchors;
    this.out = out;
  }

  public static void main(String[] args) {
    String address = System.getenv("POSTGRES_ADDRESS");
    String copy = args[0];
    List<String> services =
        copy.isEmpty() ? SERVICES : List.of(copy.substring(0, copy.indexOf('_')));
    Map<String, DataSource> open = new HashMap<>();
    Function<String, DataSource> databases =
        name ->
            open.computeIfAbsent(
                name,
                unused -> {
                  String service = name.contains("_") ? name.substring(0, name.indexOf('_')) : name;
                  return new SingleConnectionDataSource(
                      "jdbc:postgresql://" + address + "/" + name,
                      service + "_support",
                      System.getenv("SUPPORT_" + service),
                      true);
                });
    boolean whole =
        new VerifyChains(databases, new Anchors(System.getenv("AUDIT_ANCHORS")), System.out)
            .run(services, copy, args.length < 2 ? null : UUID.fromString(args[1]));
    System.exit(whole ? 0 : 1);
  }

  boolean run(List<String> services, String copy, UUID only) {
    List<AuditVerifier.Anchor> known = new ArrayList<>(anchors.all());
    out.println(known.isEmpty() ? "anchors: none" : "anchors: " + known.size());
    Set<UUID> tenants = only == null ? everybody(known) : Set.of(only);
    known.addAll(copied(tenants));
    boolean whole = true;
    for (String service : services) {
      JdbcTemplate database = new JdbcTemplate(databases.apply(copy.isEmpty() ? service : copy));
      Map<UUID, List<AuditVerifier.Anchor>> written =
          known.stream()
              .filter(anchor -> anchor.service().equals(service))
              .collect(groupingBy(AuditVerifier.Anchor::tenant));
      boolean isThere = has(database, "audit_log") && has(database, "audit_chain_head");
      if (written.isEmpty() && !isThere) {
        out.println("NONE " + service + " has not run yet");
        continue;
      }
      AuditVerifier verifier = new AuditVerifier(database);
      for (UUID tenant : tenants) {
        if (!isThere && !written.containsKey(tenant)) {
          continue;
        }
        AuditVerifier.Chain chain =
            isThere
                ? check(database, verifier, tenant, written.getOrDefault(tenant, List.of()))
                : new AuditVerifier.Chain(0, 1L);
        boolean ok = chain.broken() == null;
        whole &= ok;
        out.println(
            ok
                ? "OK " + service + " " + tenant + " " + chain.count()
                : "BROKEN " + service + " " + tenant + " at " + chain.broken());
      }
    }
    return whole;
  }

  private static AuditVerifier.Chain check(
      JdbcTemplate database,
      AuditVerifier verifier,
      UUID tenant,
      List<AuditVerifier.Anchor> written) {
    enter(database, tenant);
    return TenantContext.<AuditVerifier.Chain, RuntimeException>call(
        TenantScope.wholeTenant(tenant), () -> verifier.check(written));
  }

  private Set<UUID> everybody(List<AuditVerifier.Anchor> known) {
    Set<UUID> tenants = new TreeSet<>();
    tenants.add(TenantScope.SYSTEM);
    known.forEach(anchor -> tenants.add(anchor.tenant()));
    tenants.addAll(listed("billing", "tenant_registry", "id"));
    for (String service : SERVICES) {
      tenants.addAll(listed(service, "tenant_ref", "tenant_id"));
    }
    return tenants;
  }

  private List<UUID> listed(String service, String table, String column) {
    JdbcTemplate database = new JdbcTemplate(databases.apply(service));
    return has(database, table)
        ? database.queryForList("select " + column + " from " + table, UUID.class)
        : List.of();
  }

  private List<AuditVerifier.Anchor> copied(Set<UUID> tenants) {
    JdbcTemplate insight = new JdbcTemplate(databases.apply("insight"));
    List<AuditVerifier.Anchor> last = new ArrayList<>();
    if (has(insight, "audit_copy")) {
      for (UUID tenant : tenants) {
        enter(insight, tenant);
        last.addAll(
            insight.query(
                """
                select distinct on (service) service, tenant_id, seq, encode(hash, 'hex')
                  from audit_copy where tenant_id = ? order by service, seq desc
                """,
                (row, number) ->
                    new AuditVerifier.Anchor(
                        row.getString(1),
                        row.getObject(2, UUID.class),
                        row.getLong(3),
                        row.getString(4)),
                tenant));
      }
    }
    return last;
  }

  private static boolean has(JdbcTemplate database, String table) {
    return Boolean.TRUE.equals(
        database.queryForObject("select to_regclass(?) is not null", Boolean.class, table));
  }

  private static void enter(JdbcTemplate database, UUID tenant) {
    database.queryForList(
        "select set_config('app.tenant_id', ?, false), set_config('app.practice_scope', '*', false)",
        tenant.toString());
  }
}
