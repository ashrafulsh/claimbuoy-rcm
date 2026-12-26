package io.claimbuoy.ledger.adapter.out.jdbc;

import io.claimbuoy.ledger.application.JournalReads;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.EntryKind;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcJournalReads implements JournalReads {

  private final JdbcClient database;

  JdbcJournalReads(JdbcClient database) {
    this.database = database;
  }

  @Override
  public List<Head> page(Wanted wanted, Place after, int most) {
    String touched =
        (wanted.encounter() == null ? "" : " and encounter_id = :encounter")
            + (wanted.claim() == null ? "" : " and claim_id = :claim")
            + (wanted.account() == null ? "" : " and account_code = :account");
    String touching =
        touched.isEmpty()
            ? ""
            : "and entry.id in (select entry_id from journal_line where practice_id = :practice"
                + touched
                + ")";
    return database
        .sql(
            """
            with found as (
              select entry.* from journal_entry entry
               where entry.practice_id = :practice %s
                 and (cast(:from as date) is null or entry.effective_on >= cast(:from as date))
                 and (cast(:to as date) is null or entry.effective_on <= cast(:to as date))
                 and (cast(:day as date) is null
                      or (entry.effective_on, entry.id) < (cast(:day as date), cast(:after as uuid)))
               order by entry.effective_on desc, entry.id desc limit :most)
            select found.*, line.debit, line.receivable
              from found
             cross join lateral (
               select sum(amount_cents) filter (where amount_cents > 0) as debit,
                      coalesce(sum(amount_cents) filter (
                        where account_code in (1100, 1200)
                          and (cast(:encounter as uuid) is null or encounter_id = :encounter)), 0)
                        as receivable
                 from journal_line where entry_id = found.id) line
             order by found.effective_on desc, found.id desc
            """
                .formatted(touching))
        .param("practice", wanted.practice())
        .param("encounter", wanted.encounter())
        .param("claim", wanted.claim())
        .param("account", wanted.account() == null ? null : wanted.account().code())
        .param("from", wanted.from())
        .param("to", wanted.to())
        .param("day", after == null ? null : after.day())
        .param("after", after == null ? null : after.id())
        .param("most", most)
        .query((row, number) -> head(row))
        .list();
  }

  @Override
  public Optional<Full> find(UUID id) {
    List<Full> rows =
        database
            .sql(
                """
                select entry.*, line.*, payer.name as payer_name,
                       (select id from journal_entry undone where undone.reverses_entry_id = entry.id)
                         as reversed_by,
                       sum(line.amount_cents) filter (where line.amount_cents > 0) over () as debit,
                       0 as receivable
                  from journal_entry entry
                  join journal_line line on line.entry_id = entry.id
                  left join payer_ref payer on payer.payer_id = line.payer_id
                 where entry.id = :id
                 order by line.no limit 5000
                """)
            .param("id", id)
            .query(
                (row, number) ->
                    new Full(
                        head(row),
                        row.getObject("reverses_entry_id", UUID.class),
                        row.getObject("reversed_by", UUID.class),
                        row.getString("reason"),
                        List.of(
                            new NamedLine(
                                JdbcJournalStore.line(row), row.getString("payer_name")))))
            .list();
    return rows.isEmpty()
        ? Optional.empty()
        : Optional.of(
            rows.getFirst().with(rows.stream().flatMap(row -> row.lines().stream()).toList()));
  }

  @Override
  public List<Balance> balances(
      UUID practice, Account account, UUID encounter, String after, int most) {
    String visit =
        encounter == null
            ? ""
            : """
              and balance.charge_line_id in (
                    select charge_line_id from journal_line
                     where encounter_id = :encounter and charge_line_id is not null)
              """;
    return database
        .sql(
            """
            select balance.*, payer.name as payer_name
              from account_balance balance
              left join payer_ref payer on payer.payer_id = balance.payer_id
             where balance.practice_id = :practice and balance.account_code = :account
               and balance.balance_cents <> 0 and balance.dim_key > :after %s
             order by balance.dim_key limit :most
            """
                .formatted(visit))
        .param("practice", practice)
        .param("account", account.code())
        .param("encounter", encounter)
        .param("after", after)
        .param("most", most)
        .query(
            (row, number) ->
                new Balance(
                    row.getString("dim_key"),
                    Account.of(row.getInt("account_code")),
                    row.getObject("charge_line_id", UUID.class),
                    row.getObject("payer_id", UUID.class),
                    row.getString("payer_name"),
                    row.getObject("patient_account_id", UUID.class),
                    row.getObject("service_date", LocalDate.class),
                    row.getLong("balance_cents")))
        .list();
  }

  private static Head head(ResultSet row) throws SQLException {
    return new Head(
        row.getObject("id", UUID.class),
        row.getObject("practice_id", UUID.class),
        EntryKind.valueOf(row.getString("kind")),
        row.getObject("effective_on", LocalDate.class),
        row.getObject("original_date", LocalDate.class),
        row.getTimestamp("posted_at").toInstant(),
        row.getLong("debit"),
        row.getLong("receivable"));
  }
}
