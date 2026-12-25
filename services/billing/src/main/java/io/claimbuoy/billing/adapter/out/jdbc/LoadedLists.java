package io.claimbuoy.billing.adapter.out.jdbc;

import static java.util.stream.Collectors.joining;

import io.claimbuoy.billing.domain.BadRow;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

final class LoadedLists {

  private static final int LONGEST_STATEMENT = 120_000;

  private final JdbcClient database;
  private final JdbcTemplate connection;
  private final JsonMapper json;
  private final String list;
  private final List<String> rowTables;

  LoadedLists(
      JdbcClient database,
      JdbcTemplate connection,
      JsonMapper json,
      String list,
      List<String> rowTables) {
    this.database = database;
    this.connection = connection;
    this.json = json;
    this.list = list;
    this.rowTables = rowTables;
  }

  static <T> String[] texts(List<T> rows, Function<T, String> text) {
    return rows.stream().map(text).toArray(String[]::new);
  }

  boolean begin(UUID id, UUID load) {
    return database
            .sql(
                """
                update %s
                   set loading = :load, loading_since = now(), status = 'UPLOADED',
                       row_count = 0, bad_rows = '[]'
                 where id = :id and status in ('UPLOADED', 'REFUSED', 'CHECKED')
                   and (loading is null or loading_since < now() - interval '2 minutes')
                """
                    .formatted(list))
            .param("load", load)
            .param("id", id)
            .update()
        == 1;
  }

  void keep(UUID id, UUID load) {
    waitLonger();
    if (database
            .sql(
                "update %s set loading_since = now() where id = :id and loading = :load"
                    .formatted(list))
            .param("id", id)
            .param("load", load)
            .update()
        == 0) {
      throw overtaken();
    }
  }

  void clear(String rowTable, UUID id, UUID load) {
    keep(id, load);
    database
        .sql("delete from %s where %s_id = :id".formatted(rowTable, list))
        .param("id", id)
        .update();
  }

  List<BadRow> insert(
      UUID id,
      Long[] lines,
      String insert,
      String given,
      String same,
      String key,
      Map<String, Object> columns) {
    int added =
        given(insert.replace("from given", "from " + given) + "on conflict do nothing", id, lines)
            .params(columns)
            .update();
    if (added == lines.length) {
      return List.of();
    }
    return given(
            """
            select line
              from (select *, row_number() over (partition by %s order by line) as turn from %s) given
             where turn > 1
                or exists (%s and old.xmin <> pg_current_xact_id()::xid)
             order by line limit 100
            """
                .formatted(key, given, same),
            id,
            lines)
        .params(columns)
        .query((row, number) -> new BadRow(row.getLong(1), "The same row is in the file twice."))
        .list();
  }

  private JdbcClient.StatementSpec given(String sql, UUID id, Long[] lines) {
    return database
        .sql(sql)
        .param("lines", lines)
        .param("tenant", TenantContext.require().tenant())
        .param("set", id);
  }

  void end(UUID id, UUID load, String status, long rows, List<BadRow> bad) {
    if (database
            .sql(
                """
                update %s
                   set status = :status, row_count = :rows, bad_rows = :bad::jsonb,
                       loading = null, loading_since = null
                 where id = :id and loading = :load
                """
                    .formatted(list))
            .param("status", status)
            .param("rows", rows)
            .param("bad", json.writeValueAsString(bad))
            .param("id", id)
            .param("load", load)
            .update()
        == 0) {
      throw overtaken();
    }
  }

  void abandon(UUID id, UUID load) {
    database
        .sql("update %s set loading = null where id = :id and loading = :load".formatted(list))
        .param("id", id)
        .param("load", load)
        .update();
  }

  void removeAbandoned() {
    waitLonger();
    String deletions =
        rowTables.stream()
            .map(
                table ->
                    ", gone_%1$s as (delete from %1$s where %2$s_id in (select id from abandoned))"
                        .formatted(table, list))
            .collect(joining());
    database
        .sql(
            """
            with abandoned as (
              update %1$s set loading = null, loading_since = null, row_count = 0
               where id in (select id from %1$s
                             where status = 'UPLOADED' and loading_since < now() - interval '1 day'
                             order by id limit 10 for update skip locked)
              returning id)%2$s
            select count(*) from abandoned
            """
                .formatted(list, deletions))
        .query(Long.class)
        .single();
  }

  void waitLonger() {
    connection.execute(
        (ConnectionCallback<Void>)
            open -> {
              open.setNetworkTimeout(Runnable::run, LONGEST_STATEMENT);
              return null;
            });
  }

  private static RuntimeException overtaken() {
    return Problems.refusal(
        HttpStatus.CONFLICT, "load-not-possible", "Another load of this list has begun.");
  }
}
