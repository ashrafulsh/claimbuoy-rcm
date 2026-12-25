package io.claimbuoy.billing.adapter.out.jdbc;

import static io.claimbuoy.billing.adapter.out.jdbc.LoadedLists.texts;

import io.claimbuoy.billing.application.FeeScheduleStore;
import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.FeeRow;
import io.claimbuoy.billing.domain.FeeSchedule;
import io.claimbuoy.billing.domain.pricing.Fee;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcFeeScheduleStore implements FeeScheduleStore {

  private static final String LINES = "fee_schedule_line";
  private static final String SELECT =
      """
      select schedule.id, payer_id, payer.name as payer_name, schedule.practice_id,
             practice.name as practice_name, schedule.name, schedule.version,
             lower(effective) as first_day, upper(effective) - 1 as last_day, schedule.status,
             row_count, bad_rows::text
        from fee_schedule schedule left join payer on payer.id = payer_id
             left join practice on practice.id = schedule.practice_id
       where (payer.id is not null or practice.id is not null)
      """;

  private final JdbcClient database;
  private final LoadedLists lists;
  private final JsonMapper json;

  JdbcFeeScheduleStore(JdbcClient database, JdbcTemplate connection, JsonMapper json) {
    this.database = database;
    this.lists = new LoadedLists(database, connection, json, "fee_schedule", List.of(LINES));
    this.json = json;
  }

  @Override
  public FeeSchedule add(UUID payer, UUID practice, String name, String version, Days effective) {
    try {
      return find(database
              .sql(
                  """
                      insert into fee_schedule
                        (tenant_id, payer_id, practice_id, name, version, effective, created_by)
                      values (:tenant, :payer, :practice, :name, :version, daterange(:first, :last, '[]'),
                              :actor)
                      returning id
                      """)
              .param("tenant", TenantContext.require().tenant())
              .param("payer", payer)
              .param("practice", practice)
              .param("name", name)
              .param("version", version)
              .param("first", effective.first())
              .param("last", effective.last())
              .param("actor", TenantContext.require().actor())
              .query(UUID.class)
              .single())
          .orElseThrow();
    } catch (DuplicateKeyException taken) {
      String detail = "There is a schedule with this name and version already.";
      throw Problems.faults(
          "version-taken", detail, List.of(new Problems.Fault("#/version", detail)));
    }
  }

  @Override
  public Optional<FeeSchedule> find(UUID id) {
    return database
        .sql(SELECT + " and schedule.id = :id")
        .param("id", id)
        .query(this::schedule)
        .optional();
  }

  @Override
  public List<FeeSchedule> before(UUID payer, UUID last, int most) {
    return database
        .sql(
            SELECT
                + """
                     and (cast(:payer as uuid) is null or payer_id = cast(:payer as uuid))
                     and (cast(:last as uuid) is null or schedule.id < cast(:last as uuid))
                   order by schedule.id desc limit :most
                  """)
        .param("payer", Objects.toString(payer, null))
        .param("last", Objects.toString(last, null))
        .param("most", most)
        .query(this::schedule)
        .list();
  }

  @Override
  public Set<UUID> ofPayer(UUID payer, Set<UUID> ids) {
    return database
        .sql("select id from fee_schedule where payer_id = :payer and id = any (:ids)")
        .param("payer", payer)
        .param("ids", ids.toArray(UUID[]::new))
        .query(UUID.class)
        .set();
  }

  @Override
  public boolean use(Set<UUID> ids) {
    return database
            .sql(
                """
                with used as (
                  select id from fee_schedule where id = any (:ids) order by id for update)
                update fee_schedule schedule set status = 'ACTIVE'
                  from used where used.id = schedule.id and status in ('CHECKED', 'ACTIVE')
                """)
            .param("ids", ids.toArray(UUID[]::new))
            .update()
        == ids.size();
  }

  @Override
  public Optional<UUID> priceList(UUID practice, LocalDate day) {
    return database
        .sql(
            """
            select id from fee_schedule
             where practice_id = :practice and status in ('CHECKED', 'ACTIVE') and effective @> :day
             order by lower(effective) desc, id desc limit 1
            """)
        .param("practice", practice)
        .param("day", day)
        .query(UUID.class)
        .optional();
  }

  @Override
  public List<Fee> fees(Set<UUID> schedules, Set<String> codes) {
    return database
        .sql(
            """
            select fee_schedule_id as schedule, code, modifier, place_of_service as place,
                   amount_cents as cents
              from fee_schedule_line where fee_schedule_id = any (:schedules) and code = any (:codes)
            """)
        .param("schedules", schedules.toArray(UUID[]::new))
        .param("codes", codes.toArray(String[]::new))
        .query(Fee.class)
        .list();
  }

  @Override
  public boolean beginLoad(UUID id, UUID load) {
    return lists.begin(id, load);
  }

  @Override
  public void clear(UUID id, UUID load) {
    lists.clear(LINES, id, load);
  }

  @Override
  public List<BadRow> store(UUID id, UUID load, List<FeeRow> slice) {
    lists.keep(id, load);
    return lists.insert(
        id,
        slice.stream().map(FeeRow::line).toArray(Long[]::new),
        """
        insert into fee_schedule_line
          (tenant_id, fee_schedule_id, code, modifier, place_of_service, amount_cents)
        select :tenant, :set, code, modifier, place, cents from given
        """,
        "unnest(:lines, :codes, :modifiers, :places, :cents)"
            + " as given (line, code, modifier, place, cents)",
        """
        select 1 from fee_schedule_line old
         where old.fee_schedule_id = :set and old.code = given.code
           and old.modifier = given.modifier and old.place_of_service = given.place
        """,
        "code, modifier, place",
        Map.of(
            "codes", texts(slice, FeeRow::code),
            "modifiers", texts(slice, FeeRow::modifier),
            "places", texts(slice, FeeRow::place),
            "cents", slice.stream().map(FeeRow::cents).toArray(Long[]::new)));
  }

  @Override
  public List<BadRow> crowded(UUID id, int most) {
    lists.waitLonger();
    return database
        .sql(
            """
            select code from fee_schedule_line where fee_schedule_id = :id
             group by code having count(*) > :most order by code limit 100
            """)
        .param("id", id)
        .param("most", most)
        .query(
            (row, number) ->
                new BadRow(
                    null, "%s has more than %d fees.".formatted(row.getString("code"), most)))
        .list();
  }

  @Override
  public FeeSchedule endLoad(
      UUID id, UUID load, FeeSchedule.Status status, long rows, List<BadRow> bad) {
    lists.end(id, load, status.name(), rows, bad);
    return find(id).orElseThrow();
  }

  @Override
  public void abandonLoad(UUID id, UUID load) {
    lists.abandon(id, load);
  }

  @Override
  public void removeAbandonedLoads() {
    lists.removeAbandoned();
  }

  private FeeSchedule schedule(ResultSet row, int number) throws SQLException {
    return new FeeSchedule(
        row.getObject("id", UUID.class),
        row.getObject("payer_id", UUID.class),
        row.getString("payer_name"),
        row.getObject("practice_id", UUID.class),
        row.getString("practice_name"),
        row.getString("name"),
        row.getString("version"),
        new Days(
            row.getObject("first_day", LocalDate.class),
            row.getObject("last_day", LocalDate.class)),
        FeeSchedule.Status.valueOf(row.getString("status")),
        row.getLong("row_count"),
        List.of(json.readValue(row.getString("bad_rows"), BadRow[].class)));
  }
}
