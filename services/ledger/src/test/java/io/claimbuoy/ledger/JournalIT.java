package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.application.JournalStore.Posted;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ContextConfiguration(initializers = LedgerServices.class)
class JournalIT {

  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Journal journal;

  private Books books;

  @BeforeEach
  void open() {
    books = new Books(database, transaction, journal);
  }

  @Test
  void anEntryIsKeptWithItsLinesAndBalances() {
    UUID entry = books.postOne(books.charge(15_000));

    assertThat(books.lines()).containsExactly("1100 15000", "4000 -15000");
    assertThat(books.balances()).containsExactly("1100 15000", "4000 -15000");
    assertThat(
            books.rows(
                "select type || ' ' || (payload -> 'payload' ->> 'entryId') from outbox"
                    + " where destination = 'cb.ledger.money.v1'"))
        .containsExactly("JournalPosted " + entry);
  }

  @Test
  void triggerRefusesUnbalancedSql() {
    UUID entry = UUID.randomUUID();

    assertThatThrownBy(() -> write(entry, 2, 15_000, -14_999))
        .rootCause()
        .hasMessageContaining("journal entry " + entry + " is not balanced")
        .hasMessageContaining("1 cents");
    assertThat(books.lines()).isEmpty();

    write(entry, 2, 15_000, -15_000);
    assertThat(books.lines()).hasSize(2);
  }

  @Test
  void entryWithoutLinesRefused() {
    assertThatThrownBy(() -> write(UUID.randomUUID(), 2))
        .rootCause()
        .hasMessageContaining("0 of 2 lines");
  }

  @Test
  void linesCannotJoinAnOldEntry() {
    UUID entry = UUID.randomUUID();
    write(entry, 2, 100, -100);

    assertThatThrownBy(() -> books.inside(() -> addLines(entry, 3, 50, -50)))
        .rootCause()
        .hasMessageContaining("4 of 2 lines");
    assertThatThrownBy(() -> write(UUID.randomUUID(), 3, 100, -100))
        .rootCause()
        .hasMessageContaining("2 of 3 lines");
  }

  @Test
  void aTenantThatChangesInsideTheTransactionIsNoWayAround() {
    UUID entry = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                books.inside(
                    () -> {
                      addEntry(entry, 2);
                      addLines(entry, 1, 15_000, -14_999);
                      return become(UUID.randomUUID());
                    }))
        .rootCause()
        .hasMessageContaining("is not balanced");
  }

  @Test
  void aLineOfAnotherOwnerIsRefusedAtOnce() {
    UUID entry = UUID.randomUUID();
    UUID other = books.practice("QFQ");
    assertThatThrownBy(
            () ->
                books.inside(
                    () -> {
                      addEntry(entry, 2);
                      addLines(entry, 1, 100, -100);
                      return addLine(entry, books.tenant, other);
                    }))
        .rootCause()
        .hasMessageContaining("journal_line_owner");

    write(entry, 2, 100, -100);
    UUID stranger = UUID.randomUUID();
    assertThatThrownBy(
            () ->
                books.inside(
                    () -> {
                      become(stranger);
                      return addLine(entry, stranger, books.practice);
                    }))
        .rootCause()
        .hasMessageContaining("journal_line_owner");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "update journal_line set amount_cents = 1",
        "delete from journal_line",
        "update journal_entry set reason = 'x'",
        "delete from journal_entry",
        "truncate journal_line",
        "alter table journal_line disable trigger all",
        "set local session_replication_role = 'replica'",
        "update gl_account set name = 'x'",
        "delete from account_balance"
      })
  void appRoleCannotUpdateOrDelete(String statement) {
    books.postOne(books.charge(15_000));

    assertThatThrownBy(() -> books.change(statement))
        .rootCause()
        .message()
        .containsAnyOf("permission denied", "must be owner");
  }

  @Test
  void reversedOnlyOnce() {
    JournalEntry charge = books.charge(15_000);
    UUID entry = books.postOne(charge);
    books.postOne(charge.mirror(entry, EntryKind.CHARGE_VOID, Books.DAY));

    assertThatThrownBy(() -> books.postOne(charge.mirror(entry, EntryKind.UNPOST, Books.DAY)))
        .rootCause()
        .hasMessageContaining("journal_entry_reverses_entry_id_key");
    assertThat(books.balances()).containsExactly("1100 0", "4000 0");
  }

  @Test
  void sameSourceTwiceIsOneEntry() {
    JournalEntry charge = books.charge(15_000);
    UUID first = books.postOne(charge);

    List<Posted> again = books.post(charge, charge, books.charge(700));

    assertThat(again.subList(0, 2)).containsOnly(new Posted(first, false));
    assertThat(again.getLast().isNew()).isTrue();
    assertThat(books.rows("select count(*)::text from journal_entry")).containsExactly("2");
    assertThat(books.difference()).isZero();
  }

  @Test
  void theSameEntryTwiceInOneCallIsOneEntry() {
    JournalEntry charge = books.charge(15_000);

    List<Posted> posted = books.post(charge, charge);

    assertThat(posted).extracting(Posted::isNew).containsExactly(true, false);
    assertThat(books.lines()).hasSize(2);
  }

  @Test
  void sameSourceNextAttemptIsNewEntry() {
    JournalEntry charge = books.charge(15_000);
    JournalEntry again =
        new JournalEntry(
            charge.practice(),
            charge.kind(),
            charge.day(),
            new Source(charge.source().type(), charge.source().id(), 2),
            null,
            null,
            charge.lines());

    assertThat(books.postOne(charge)).isNotEqualTo(books.postOne(again));
    assertThat(books.balances()).containsExactly("1100 30000", "4000 -30000");
  }

  @Test
  void theLargestEntryIsPosted() {
    Dimensions about = new Dimensions(null, null, null, books.payer, null, null, Books.DAY);
    List<JournalLine> lines =
        IntStream.range(0, 2_500)
            .boxed()
            .flatMap(
                at ->
                    List.of(
                        new JournalLine(
                            Account.AR_INSURANCE,
                            at + 1L,
                            new Dimensions(
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                UUID.randomUUID(),
                                books.payer,
                                null,
                                UUID.randomUUID(),
                                Books.DAY)),
                        new JournalLine(Account.CHARGES, -(at + 1L), about))
                        .stream())
            .toList();

    books.postOne(
        new JournalEntry(
            books.practice,
            EntryKind.REMITTANCE,
            Books.DAY,
            new Source(SourceType.ENCOUNTER, UUID.randomUUID(), 1),
            null,
            null,
            lines));

    assertThat(books.rows("select count(*)::text from journal_line")).containsExactly("5000");
    assertThat(
            books.inside(
                () ->
                    database
                        .sql(
                            "select max(octet_length(payload::text)) from outbox"
                                + " where type = 'JournalPosted'")
                        .query(Long.class)
                        .single()))
        .isLessThan(2_000_000);
  }

  @Test
  void anAmountAtTheBorderIsKeptAndTheNextOneRefused() {
    JournalEntry charge = books.charge(Long.MAX_VALUE);
    books.postOne(charge);

    assertThatThrownBy(() -> books.postOne(books.charge(2)))
        .rootCause()
        .hasMessageContaining("bigint out of range");
    assertThat(books.balances())
        .containsExactly("1100 " + Long.MAX_VALUE, "4000 " + -Long.MAX_VALUE);
  }

  private void write(UUID entry, int count, long... cents) {
    books.inside(
        () -> {
          addEntry(entry, count);
          return addLines(entry, 1, cents);
        });
  }

  private void addEntry(UUID entry, int count) {
    database
        .sql(
            """
            insert into journal_entry
              (id, tenant_id, practice_id, kind, effective_on, source_type, source_id, line_count)
            values (?, ?, ?, 'CHARGE', '2026-12-26', 'ENCOUNTER', gen_random_uuid(), ?)
            """)
        .params(entry, books.tenant, books.practice, count)
        .update();
  }

  private String become(UUID tenant) {
    return database
        .sql("select set_config('app.tenant_id', ?, true)")
        .param(tenant.toString())
        .query(String.class)
        .single();
  }

  private int addLine(UUID entry, UUID tenant, UUID practice) {
    return database
        .sql(
            """
            insert into journal_line (entry_id, no, tenant_id, practice_id, account_code, amount_cents)
            values (?, 3, ?, ?, 4000, 5000)
            """)
        .params(entry, tenant, practice)
        .update();
  }

  private int addLines(UUID entry, int first, long... cents) {
    return database
        .sql(
            """
            insert into journal_line (entry_id, no, tenant_id, practice_id, account_code, amount_cents)
            select ?, ? + place - 1, ?, ?, 4000, cents
              from unnest(?::bigint[]) with ordinality as line (cents, place)
            """)
        .params(
            entry,
            first,
            books.tenant,
            books.practice,
            Arrays.stream(cents).boxed().toArray(Long[]::new))
        .update();
  }
}
