package io.claimbuoy.platform.reference;

import static java.util.stream.Collectors.toMap;

import io.claimbuoy.platform.messaging.Event;
import io.claimbuoy.platform.messaging.EventReader;
import io.claimbuoy.platform.tenancy.TenantContext;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.ToIntFunction;
import org.springframework.jdbc.core.JdbcTemplate;

class ReferenceReader implements EventReader {

  private record TenantState(String status, int version) {}

  private record PracticeState(
      UUID practiceId, String code, String name, String npi, String timeZone, int version) {}

  private final TenantRefs tenants;
  private final JdbcTemplate database;

  ReferenceReader(TenantRefs tenants, JdbcTemplate database) {
    this.tenants = tenants;
    this.database = database;
  }

  @Override
  public String name() {
    return "reference";
  }

  @Override
  public Set<String> topics() {
    return Set.of("cb.billing.reference.v1");
  }

  @Override
  public void apply(List<Event> events) {
    of(events, "TenantChanged", TenantState.class).stream()
        .max(Comparator.comparingInt(TenantState::version))
        .ifPresent(this::keep);
    List<PracticeState> practices =
        newest(
            events,
            "PracticeChanged",
            PracticeState.class,
            PracticeState::practiceId,
            PracticeState::version);
    if (!practices.isEmpty()) {
      keep(practices);
    }
  }

  static <T> List<T> newest(
      List<Event> events,
      String type,
      Class<T> payload,
      Function<T, UUID> id,
      ToIntFunction<T> version) {
    return List.copyOf(
        of(events, type, payload).stream()
            .collect(
                toMap(
                    id,
                    Function.identity(),
                    BinaryOperator.maxBy(Comparator.comparingInt(version))))
            .values());
  }

  private static <T> List<T> of(List<Event> events, String type, Class<T> payload) {
    return events.stream()
        .filter(event -> event.eventType().equals(type))
        .map(event -> event.payload(payload))
        .toList();
  }

  private void keep(TenantState state) {
    UUID tenant = TenantContext.require().tenant();
    tenants.ensureTenant(tenant);
    tenants.change(tenant, state.status(), state.version());
  }

  private void keep(List<PracticeState> practices) {
    UUID tenant = TenantContext.require().tenant();
    database.batchUpdate(
        """
        insert into practice_ref (practice_id, tenant_id, code, name, npi, time_zone, version)
        values (?, ?, ?, ?, ?, ?, ?)
        on conflict (practice_id) do update
          set code = excluded.code, name = excluded.name, npi = excluded.npi,
              time_zone = excluded.time_zone, version = excluded.version
        where practice_ref.version < excluded.version
        """,
        practices.stream()
            .map(
                practice ->
                    new Object[] {
                      practice.practiceId(),
                      tenant,
                      practice.code(),
                      practice.name(),
                      practice.npi(),
                      practice.timeZone(),
                      practice.version()
                    })
            .toList());
  }
}
