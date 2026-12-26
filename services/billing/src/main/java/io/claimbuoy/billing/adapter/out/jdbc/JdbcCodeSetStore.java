package io.claimbuoy.billing.adapter.out.jdbc;

import static io.claimbuoy.billing.adapter.out.jdbc.LoadedLists.texts;

import io.claimbuoy.billing.application.CodeSetStore;
import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.billing.domain.ChargeNote;
import io.claimbuoy.billing.domain.CodeRow;
import io.claimbuoy.billing.domain.CodeSet;
import io.claimbuoy.billing.domain.CodeSet.Status;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.claim.CategoryRole;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcCodeSetStore implements CodeSetStore {

  private static final String COLUMNS =
      """
      id, kind, name, version, lower(effective) as first_day, upper(effective) - 1 as last_day,
      source, licence_attested_by, licence_attested_at, status, row_count, bad_rows::text
      """;

  private final JdbcClient database;
  private final LoadedLists lists;
  private final JsonMapper json;

  JdbcCodeSetStore(JdbcClient database, JdbcTemplate connection, JsonMapper json) {
    this.database = database;
    this.lists =
        new LoadedLists(
            database,
            connection,
            json,
            "code_set",
            List.of("code_entry", "code_pair_edit", "code_unit_edit"));
    this.json = json;
  }

  @Override
  public CodeSet add(CodeSet wanted) {
    try {
      return database
          .sql(
              """
              insert into code_set
                (tenant_id, kind, name, version, effective, source, licence_attested_by,
                 licence_attested_at, created_by)
              values (:tenant, :kind, :name, :version, daterange(:first, :last, '[]'), :source,
                      :attestedBy, :attestedAt, :actor)
              returning\s"""
                  + COLUMNS)
          .param("tenant", TenantContext.require().tenant())
          .param("kind", wanted.kind().name())
          .param("name", wanted.name())
          .param("version", wanted.version())
          .param("first", wanted.effective().first())
          .param("last", wanted.effective().last())
          .param("source", wanted.source())
          .param("attestedBy", wanted.attestedBy())
          .param("attestedAt", Timestamp.from(wanted.attestedAt()))
          .param("actor", TenantContext.require().actor())
          .query(this::set)
          .single();
    } catch (DuplicateKeyException taken) {
      throw Problems.faults(
          "version-taken",
          "Another list of this kind has this version.",
          List.of(new Problems.Fault("#/version", "Another list of this kind has this version.")));
    }
  }

  @Override
  public Optional<CodeSet> find(UUID id) {
    return database
        .sql("select " + COLUMNS + " from code_set where id = :id")
        .param("id", id)
        .query(this::set)
        .optional();
  }

  @Override
  public Optional<CodeSet> inForce(CodeSet.Kind kind, LocalDate on) {
    return database
        .sql(
            "select "
                + COLUMNS
                + " from code_set where kind = :kind and status = 'ACTIVE' and effective @> :on")
        .param("kind", kind.name())
        .param("on", on)
        .query(this::set)
        .optional();
  }

  @Override
  public List<CodeSet> before(UUID last, int most) {
    return database
        .sql(
            "select "
                + COLUMNS
                + """
                   from code_set
                  where cast(:last as uuid) is null or id < cast(:last as uuid)
                  order by id desc limit :most
                """)
        .param("last", last == null ? null : last.toString())
        .param("most", most)
        .query(this::set)
        .list();
  }

  @Override
  public boolean beginLoad(UUID id, UUID load) {
    return lists.begin(id, load);
  }

  @Override
  public void clear(CodeSet set, UUID load) {
    lists.clear(table(set.kind()), set.id(), load);
  }

  @Override
  public List<BadRow> store(CodeSet set, UUID load, List<CodeRow> slice) {
    lists.keep(set.id(), load);
    return switch (set.kind()) {
      case PAIR_EDIT -> pairs(set.id(), all(slice, CodeRow.Pair.class));
      case UNIT_EDIT -> units(set.id(), all(slice, CodeRow.Units.class));
      default -> entries(set.id(), all(slice, CodeRow.Entry.class));
    };
  }

  private List<BadRow> entries(UUID set, List<CodeRow.Entry> rows) {
    return lists.insert(
        set,
        lines(rows),
        """
        insert into code_entry (tenant_id, code_set_id, code, description, effective, attributes)
        select :tenant, :set, code, description, daterange(first, last, '[]'),
               case when role is not null then jsonb_build_object('role', role) end
          from given
        """,
        "unnest(:lines, :codes, :descriptions, :first::date[], :last::date[], :roles)"
            + " as given (line, code, description, first, last, role)",
        """
        select 1 from code_entry old
         where old.code_set_id = :set and old.code = given.code
           and old.effective = daterange(given.first, given.last, '[]')
        """,
        "code, first, last",
        Map.of(
            "codes", texts(rows, CodeRow.Entry::code),
            "descriptions", texts(rows, CodeRow.Entry::description),
            "roles", texts(rows, row -> Objects.toString(row.role(), null)),
            "first", texts(rows, row -> row.effective().first().toString()),
            "last", texts(rows, row -> Objects.toString(row.effective().last(), null))));
  }

  private List<BadRow> pairs(UUID set, List<CodeRow.Pair> rows) {
    return lists.insert(
        set,
        lines(rows),
        """
        insert into code_pair_edit
          (tenant_id, code_set_id, column_one, column_two, modifier_allowed, effective)
        select :tenant, :set, one, two, allowed, daterange(first, last, '[]') from given
        """,
        "unnest(:lines, :one, :two, :allowed, :first::date[], :last::date[])"
            + " as given (line, one, two, allowed, first, last)",
        """
        select 1 from code_pair_edit old
         where old.code_set_id = :set and old.column_one = given.one and old.column_two = given.two
           and old.effective = daterange(given.first, given.last, '[]')
        """,
        "one, two, first, last",
        Map.of(
            "one", texts(rows, CodeRow.Pair::columnOne),
            "two", texts(rows, CodeRow.Pair::columnTwo),
            "allowed", rows.stream().map(CodeRow.Pair::modifierAllowed).toArray(Boolean[]::new),
            "first", texts(rows, row -> row.effective().first().toString()),
            "last", texts(rows, row -> Objects.toString(row.effective().last(), null))));
  }

  private List<BadRow> units(UUID set, List<CodeRow.Units> rows) {
    return lists.insert(
        set,
        lines(rows),
        """
        insert into code_unit_edit (tenant_id, code_set_id, code, max_units, basis)
        select :tenant, :set, code, most, basis from given
        """,
        "unnest(:lines, :codes, :most, :basis) as given (line, code, most, basis)",
        "select 1 from code_unit_edit old where old.code_set_id = :set and old.code = given.code",
        "code",
        Map.of(
            "codes", texts(rows, CodeRow.Units::code),
            "most", rows.stream().map(CodeRow.Units::most).toArray(Integer[]::new),
            "basis", texts(rows, row -> row.basis().name())));
  }

  @Override
  public List<BadRow> overlaps(CodeSet set) {
    lists.waitLonger();
    String key =
        switch (set.kind()) {
          case UNIT_EDIT -> null;
          case PAIR_EDIT -> "column_one, column_two";
          default -> "code";
        };
    return key == null
        ? List.of()
        : database
            .sql(
                """
                select concat_ws(' with ', %1$s) as code, lower(effective) as first_day
                  from (select %1$s, effective,
                               lag(effective) over (partition by %1$s order by effective) as earlier
                          from %2$s where code_set_id = :id) days
                 where earlier && effective limit 100
                """
                    .formatted(key, table(set.kind())))
            .param("id", set.id())
            .query(
                (row, number) ->
                    new BadRow(
                        null,
                        row.getString(1)
                            + " is valid twice from "
                            + row.getObject(2, LocalDate.class)))
            .list();
  }

  @Override
  public CodeSet endLoad(UUID id, UUID load, Status status, long rows, List<BadRow> bad) {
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

  @Override
  public void lockKind(CodeSet.Kind kind) {
    database
        .sql("select pg_advisory_xact_lock(hashtextextended(:lock, 0))::text")
        .param("lock", "code_set " + TenantContext.require().tenant() + " " + kind)
        .query(String.class)
        .single();
  }

  @Override
  public boolean wouldSplitAnother(CodeSet set) {
    return database
        .sql(
            """
            select exists (
              select 1 from code_set old join code_set fresh on fresh.id = :id
               where old.kind = fresh.kind and old.status = 'ACTIVE'
                 and lower(old.effective) < lower(fresh.effective)
                 and not upper_inf(fresh.effective)
                 and (upper_inf(old.effective) or upper(old.effective) > upper(fresh.effective)))
            """)
        .param("id", set.id())
        .query(Boolean.class)
        .single();
  }

  @Override
  public void giveWayTo(CodeSet set) {
    database
        .sql(
            """
            update code_set old
               set status = case when old.effective <@ fresh.effective then 'RETIRED' else 'ACTIVE' end,
                   effective = case when old.effective <@ fresh.effective then old.effective
                                    else old.effective - fresh.effective end
              from code_set fresh
             where fresh.id = :id and old.kind = fresh.kind and old.status = 'ACTIVE'
               and old.effective && fresh.effective
            """)
        .param("id", set.id())
        .update();
  }

  @Override
  public Optional<CodeSet> activate(UUID id) {
    return database
        .sql(
            "update code_set set status = 'ACTIVE' where id = :id and status = 'CHECKED' returning "
                + COLUMNS)
        .param("id", id)
        .query(this::set)
        .optional();
  }

  @Override
  public Set<String> known(CodeSet.Kind kind, Map<String, LocalDate> codes) {
    List<String> asked = List.copyOf(codes.keySet());
    return database
        .sql(
            """
            select distinct entry.code
              from unnest(:codes::text[], :days::date[]) wanted (code, day)
              join code_set on code_set.kind = :kind and code_set.status = 'ACTIVE'
               and code_set.effective @> wanted.day
              join code_entry entry on entry.code_set_id = code_set.id
               and entry.code = wanted.code and entry.effective @> wanted.day
            """)
        .param("kind", kind.name())
        .param("codes", asked.toArray(String[]::new))
        .param(
            "days", asked.stream().map(code -> codes.get(code).toString()).toArray(String[]::new))
        .query(String.class)
        .set();
  }

  @Override
  public Map<String, String> described(CodeSet.Kind kind, Set<String> codes, LocalDate day) {
    return database
        .sql(
            """
            select entry.code, entry.description
              from code_set join code_entry entry on entry.code_set_id = code_set.id
             where code_set.kind = :kind and code_set.status = 'ACTIVE' and code_set.effective @> :day
               and entry.code = any(:codes) and entry.effective @> :day
            """)
        .param("kind", kind.name())
        .param("codes", codes.toArray(String[]::new))
        .param("day", day)
        .query(Found.class)
        .list()
        .stream()
        .collect(Collectors.toMap(Found::code, Found::description, (first, second) -> first));
  }

  @Override
  public Map<Code, Meaning> meanings(Set<Code> codes, LocalDate day) {
    List<Code> asked = List.copyOf(codes);
    Map<Code, Meaning> found = new HashMap<>();
    database
        .sql(
            """
            select wanted.kind, wanted.code, entry.description, entry.attributes ->> 'role' as role
              from unnest(:kinds::text[], :codes::text[]) wanted (kind, code)
              join code_set on code_set.kind = wanted.kind and code_set.status = 'ACTIVE'
               and code_set.effective @> cast(:day as date)
              join code_entry entry on entry.code_set_id = code_set.id
               and entry.code = wanted.code and entry.effective @> cast(:day as date)
            """)
        .param("kinds", asked.stream().map(one -> one.kind().name()).toArray(String[]::new))
        .param("codes", asked.stream().map(Code::code).toArray(String[]::new))
        .param("day", day)
        .query(
            row -> {
              String role = row.getString("role");
              found.put(
                  new Code(CodeSet.Kind.valueOf(row.getString("kind")), row.getString("code")),
                  new Meaning(
                      row.getString("description"),
                      role == null ? null : CategoryRole.valueOf(role)));
            });
    return found;
  }

  @Override
  public List<ChargeNote.UnitLimit> unitLimits(Set<String> codes, LocalDate day) {
    return database
        .sql(
            """
            select edit.code, min(edit.max_units) as most, bool_or(edit.basis = 'DAY') as per_day
              from code_set join code_unit_edit edit on edit.code_set_id = code_set.id
             where code_set.kind = 'UNIT_EDIT' and code_set.status = 'ACTIVE'
               and code_set.effective @> :day and edit.code = any(:codes)
             group by edit.code
            """)
        .param("codes", codes.toArray(String[]::new))
        .param("day", day)
        .query(
            (row, number) ->
                new ChargeNote.UnitLimit(
                    row.getString("code"), row.getInt("most"), row.getBoolean("per_day")))
        .list();
  }

  @Override
  public List<ChargeNote.Pair> pairs(Set<String> codes, LocalDate day) {
    return database
        .sql(
            """
            select edit.column_one, edit.column_two, bool_and(edit.modifier_allowed) as allowed
              from code_set join code_pair_edit edit on edit.code_set_id = code_set.id
             where code_set.kind = 'PAIR_EDIT' and code_set.status = 'ACTIVE'
               and code_set.effective @> :day and edit.effective @> :day
               and edit.column_one = any(:codes) and edit.column_two = any(:codes)
             group by edit.column_one, edit.column_two
             order by edit.column_one, edit.column_two limit 1000
            """)
        .param("codes", codes.toArray(String[]::new))
        .param("day", day)
        .query(
            (row, number) ->
                new ChargeNote.Pair(
                    row.getString("column_one"),
                    row.getString("column_two"),
                    row.getBoolean("allowed")))
        .list();
  }

  @Override
  public List<Listed> listed(UUID set, String code) {
    return database
        .sql(
            """
            select code, description, lower(effective) as first_day,
                   upper(effective) - 1 as last_day
              from code_entry where code_set_id = :set and code = :code
             order by effective limit 1000
            """)
        .param("set", set)
        .param("code", code)
        .query((row, number) -> new Listed(row.getString(1), row.getString(2), days(row)))
        .list();
  }

  @Override
  public List<Found> search(UUID set, String text, LocalDate on, int most) {
    return database
        .sql(
            """
            select code, description from (
              (select code, description, 0 as place from code_entry
                where code_set_id = :set and effective @> :on and lower(code) like :start
                order by lower(code) using ~<~ limit :most)
              union all
              (select code, description, 1 from code_entry
                where code_set_id = :set and effective @> :on and lower(code) not like :start
                  and search @@ websearch_to_tsquery('english', :text)
                order by code limit :most)) found
             order by place, code limit :most
            """)
        .param("set", set)
        .param("on", on)
        .param("start", Like.literal(text) + "%")
        .param("text", text)
        .param("most", most)
        .query(Found.class)
        .list();
  }

  private CodeSet set(ResultSet row, int number) throws SQLException {
    return new CodeSet(
        row.getObject("id", UUID.class),
        CodeSet.Kind.valueOf(row.getString("kind")),
        row.getString("name"),
        row.getString("version"),
        days(row),
        row.getString("source"),
        row.getString("licence_attested_by"),
        row.getTimestamp("licence_attested_at").toInstant(),
        Status.valueOf(row.getString("status")),
        row.getLong("row_count"),
        Stream.of(json.readValue(row.getString("bad_rows"), BadRow[].class)).toList());
  }

  private static Days days(ResultSet row) throws SQLException {
    return new Days(
        row.getObject("first_day", LocalDate.class), row.getObject("last_day", LocalDate.class));
  }

  private static String table(CodeSet.Kind kind) {
    return switch (kind) {
      case PAIR_EDIT -> "code_pair_edit";
      case UNIT_EDIT -> "code_unit_edit";
      default -> "code_entry";
    };
  }

  private static <T extends CodeRow> List<T> all(List<CodeRow> rows, Class<T> type) {
    return rows.stream().map(type::cast).toList();
  }

  private static Long[] lines(List<? extends CodeRow> rows) {
    return rows.stream().map(CodeRow::line).toArray(Long[]::new);
  }
}
