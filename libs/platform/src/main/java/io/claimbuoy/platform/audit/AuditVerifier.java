package io.claimbuoy.platform.audit;

import io.claimbuoy.platform.tenancy.TenantContext;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;

public final class AuditVerifier {

  public record Anchor(String service, UUID tenant, long seq, String hash) {}

  public record Chain(long count, Long broken) {}

  private record Head(long seq, byte[] hash, long last) {}

  private static final int SLICE = 1000;

  private final JdbcTemplate database;

  public AuditVerifier(JdbcTemplate database) {
    this.database = database;
  }

  public Chain check(List<Anchor> anchors) {
    UUID tenant = TenantContext.require().tenant();
    Head head = head(tenant);
    Map<Long, List<Anchor>> bySeq = anchors.stream().collect(Collectors.groupingBy(Anchor::seq));
    byte[] previous = HashChain.start();
    long done = 0;
    List<AuditRow> slice;
    do {
      slice = after(tenant, done, head.seq());
      for (AuditRow row : slice) {
        if (row.seq() != done + 1
            || !Arrays.equals(row.previous(), previous)
            || !follows(row, previous)
            || !agree(bySeq.remove(row.seq()), row.hash())) {
          return new Chain(done, done + 1);
        }
        previous = row.hash();
        done++;
      }
    } while (slice.size() == SLICE);
    boolean whole =
        done == head.seq()
            && head.last() == head.seq()
            && Arrays.equals(previous, head.hash())
            && bySeq.isEmpty();
    return new Chain(done, whole ? null : Long.valueOf(done + 1));
  }

  private static boolean follows(AuditRow row, byte[] previous) {
    try {
      return Arrays.equals(row.hash(), HashChain.next(previous, row.columns()));
    } catch (IllegalArgumentException noSpelling) {
      return false;
    }
  }

  private static boolean agree(List<Anchor> anchors, byte[] hash) {
    String written = HexFormat.of().formatHex(hash);
    return anchors == null || anchors.stream().allMatch(anchor -> anchor.hash().equals(written));
  }

  private Head head(UUID tenant) {
    return database.queryForObject(
        """
        select coalesce(h.seq, 0) as seq, h.hash, l.last
          from (select coalesce(max(seq), 0) as last from audit_log where tenant_id = ?) l
          left join audit_chain_head h on h.tenant_id = ?
        """,
        (row, number) ->
            new Head(
                row.getLong("seq"),
                row.getBytes("hash") == null ? HashChain.start() : row.getBytes("hash"),
                row.getLong("last")),
        tenant,
        tenant);
  }

  private List<AuditRow> after(UUID tenant, long done, long last) {
    return database.query(
        AuditRow.SELECT + " where tenant_id = ? and seq > ? and seq <= ? order by seq limit ?",
        AuditRow::read,
        tenant,
        done,
        last,
        SLICE);
  }
}
