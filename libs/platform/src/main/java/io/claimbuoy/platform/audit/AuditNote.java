package io.claimbuoy.platform.audit;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

public final class AuditNote {

  private static final int LONGEST_TEXT = 500;

  private final TenantScope scope = TenantContext.require();
  private final AuditAction action;
  private final AuditSubject subject;
  private final UUID id;
  private final UUID practice;
  private final Map<String, Object> detail = new HashMap<>();
  private final TreeSet<String> hidden = new TreeSet<>();
  private boolean denied;

  AuditNote(AuditAction action, AuditSubject subject, UUID id, UUID practice) {
    this.action = action;
    this.subject = subject;
    this.id = id;
    this.practice = practice;
  }

  public AuditNote with(AuditField field, Object value) {
    if (value != null) {
      put(field, plain(value));
    }
    return this;
  }

  public AuditNote changed(AuditField field, Object before, Object after) {
    Object old = field.isSensitive() ? before : plain(before);
    Object now = field.isSensitive() ? after : plain(after);
    if (!Objects.equals(old, now)) {
      Map<String, Object> change = new HashMap<>();
      change.put("old", old);
      change.put("new", now);
      put(field, change);
    }
    return this;
  }

  AuditNote denied() {
    denied = true;
    return this;
  }

  private void put(AuditField field, Object value) {
    if (field.isSensitive()) {
      hidden.add(field.key());
    } else {
      detail.put(field.key(), value);
    }
  }

  private static Object plain(Object value) {
    return switch (value) {
      case null -> null;
      case Boolean flag -> flag;
      case Integer number -> number;
      case Long number -> number;
      case Enum<?> name -> name.name();
      case UUID id -> id.toString();
      case String text ->
          text.length() <= LONGEST_TEXT ? text : text.substring(0, LONGEST_TEXT) + "...";
      case Collection<?> items -> items.stream().map(AuditNote::plain).sorted().toList();
      default ->
          throw new IllegalArgumentException(value.getClass() + " does not belong in an entry");
    };
  }

  TenantScope scope() {
    return scope;
  }

  Map<String, Object> columns() {
    Map<String, Object> columns = new HashMap<>();
    columns.put("action", action.name());
    columns.put("entity_type", subject.name());
    columns.put("entity_id", AuditRow.text(id));
    columns.put("practice_id", AuditRow.text(practice));
    columns.put("outcome", denied ? "DENIED" : "OK");
    Map<String, Object> said = new HashMap<>(detail);
    if (!hidden.isEmpty()) {
      said.put("hidden", hidden.stream().toList());
    }
    columns.put("detail", said);
    return columns;
  }
}
