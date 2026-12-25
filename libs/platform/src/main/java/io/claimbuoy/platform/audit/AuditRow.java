package io.claimbuoy.platform.audit;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

record AuditRow(long seq, Map<String, Object> columns, byte[] previous, byte[] hash) {

  static final String SELECT =
      """
      select tenant_id, seq, id, at, actor_id, actor_kind, action, entity_type, entity_id,
             practice_id, outcome, abbrev(source_ip) as source_ip, detail::text as detail, trace_id,
             prev_hash, hash
        from audit_log
      """;

  private static final String[] TEXTS = {
    "tenant_id",
    "id",
    "actor_id",
    "actor_kind",
    "action",
    "entity_type",
    "entity_id",
    "practice_id",
    "outcome",
    "trace_id"
  };

  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

  static AuditRow read(ResultSet row, int number) throws SQLException {
    Map<String, Object> columns = new HashMap<>();
    for (String name : TEXTS) {
      columns.put(name, row.getString(name));
    }
    long seq = row.getLong("seq");
    columns.put("seq", seq);
    columns.put("at", row.getTimestamp("at").toInstant());
    String literal = row.getString("source_ip");
    String known = address(literal);
    columns.put("source_ip", known == null ? literal : known);
    columns.put("detail", detail(row.getString("detail")));
    return new AuditRow(seq, columns, row.getBytes("prev_hash"), row.getBytes("hash"));
  }

  private static Map<?, ?> detail(String text) {
    try {
      return JSON.readValue(text, Map.class);
    } catch (JacksonException noObject) {
      return null;
    }
  }

  static String address(String literal) {
    if (literal == null) {
      return null;
    }
    try {
      return InetAddress.getByAddress(InetAddress.ofLiteral(literal).getAddress()).getHostAddress();
    } catch (IllegalArgumentException | UnknownHostException noAddress) {
      return null;
    }
  }

  static String text(UUID id) {
    return id == null ? null : id.toString();
  }
}
