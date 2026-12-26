package io.claimbuoy.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalEntry;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.Source;
import io.claimbuoy.ledger.domain.SourceType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
class BalanceIT {

  private static final int THREADS = 16;
  private static final int ENTRIES = 1_000;

  @Autowired private JdbcClient database;
  @Autowired private TransactionTemplate transaction;
  @Autowired private Journal journal;

  private Books books;

  @BeforeEach
  void open() {
    books = new Books(database, transaction, journal);
  }

  @Test
  void parallelPostingsNoDeadlock() throws Exception {
    List<UUID> lines = IntStream.range(0, 20).mapToObj(at -> UUID.randomUUID()).toList();
    long before = deadlocks();
    try (ExecutorService workers = Executors.newFixedThreadPool(THREADS)) {
      List<Future<?>> all = new ArrayList<>();
      for (int at = 0; at < ENTRIES; at++) {
        JournalEntry entry = mixed(lines, new Random(at));
        all.add(workers.submit(() -> books.postOne(entry)));
      }
      for (Future<?> one : all) {
        one.get();
      }
    }

    assertThat(books.rows("select count(*)::text from journal_entry"))
        .containsExactly(Integer.toString(ENTRIES));
    assertThat(books.difference()).isZero();
    assertThat(deadlocks()).isEqualTo(before);
  }

  @ParameterizedTest
  @ValueSource(longs = {1, 2, 3, 4, 5})
  void anyListOfEntriesAndReversalsAddsUp(long seed) {
    Random random = new Random(seed);
    List<UUID> lines = IntStream.range(0, 6).mapToObj(at -> UUID.randomUUID()).toList();
    List<JournalEntry> entries =
        IntStream.range(0, 40).mapToObj(at -> mixed(lines, random)).toList();
    List<UUID> ids = new ArrayList<>();
    books.post(entries.toArray(JournalEntry[]::new)).forEach(posted -> ids.add(posted.id()));
    List<Integer> undone = new ArrayList<>(IntStream.range(0, 40).boxed().toList());
    Collections.shuffle(undone, random);

    books.post(
        undone.subList(0, 25).stream()
            .map(at -> entries.get(at).mirror(ids.get(at), EntryKind.UNPOST, Books.DAY))
            .toArray(JournalEntry[]::new));

    assertThat(books.rows("select sum(amount_cents)::text from journal_line")).containsExactly("0");
    assertThat(books.difference()).isZero();

    books.post(
        undone.subList(25, 40).stream()
            .map(at -> entries.get(at).mirror(ids.get(at), EntryKind.UNPOST, Books.DAY))
            .toArray(JournalEntry[]::new));

    assertThat(books.rows("select distinct balance_cents::text from account_balance"))
        .containsExactly("0");
  }

  @Test
  void everyAccountAddsUpUnderItsOwnKey() {
    UUID line = UUID.randomUUID();
    UUID patient = UUID.randomUUID();
    Dimensions about =
        new Dimensions(
            line, UUID.randomUUID(), UUID.randomUUID(), books.payer, patient, null, Books.DAY);
    List<JournalLine> lines = new ArrayList<>();
    for (Account account : Account.values()) {
      lines.add(new JournalLine(account, 100, about));
      lines.add(new JournalLine(account, -40, about));
      lines.add(new JournalLine(account, -60, about));
      lines.add(new JournalLine(account, 7, about));
    }
    lines.add(new JournalLine(Account.BANK, -7L * Account.values().length, about));

    books.postOne(entry(lines));

    String own = books.practice.toString();
    assertThat(
            books.rows(
                "select account_code || ' ' || dim_key from account_balance order by account_code"))
        .containsExactly(
            "1010 " + own,
            "1020 " + own,
            "1100 " + line + ":" + books.payer,
            "1200 " + line + ":" + patient,
            "2100 " + own + ":" + books.payer,
            "2200 " + patient,
            "2300 " + own + ":" + books.payer,
            "2310 " + own + ":" + books.payer,
            "2400 " + own,
            "4000 " + own,
            "4100 " + own,
            "4110 " + own,
            "4200 " + own,
            "4210 " + own,
            "4300 " + own,
            "5100 " + own);
    assertThat(
            books.rows(
                """
                select account_code || ' ' || concat_ws(',',
                         case when charge_line_id is not null then 'line' end,
                         case when payer_id is not null then 'payer' end,
                         case when patient_account_id is not null then 'patient' end,
                         service_date)
                  from account_balance where account_code < 2400 order by account_code
                """))
        .containsExactly(
            "1010 ",
            "1020 ",
            "1100 line,payer,2026-12-20",
            "1200 line,patient,2026-12-20",
            "2100 payer",
            "2200 patient",
            "2300 payer",
            "2310 payer");
  }

  private JournalEntry mixed(List<UUID> lines, Random random) {
    List<UUID> order = new ArrayList<>(lines);
    Collections.shuffle(order, random);
    List<JournalLine> made = new ArrayList<>();
    long sum = 0;
    for (UUID line : order.subList(0, 5)) {
      long cents = 1 + random.nextInt(10_000);
      Dimensions about = new Dimensions(line, null, null, books.payer, null, null, Books.DAY);
      made.add(new JournalLine(Account.AR_INSURANCE, cents, about));
      sum += cents;
    }
    made.add(new JournalLine(Account.CHARGES, -sum, Dimensions.NONE));
    return entry(made);
  }

  private JournalEntry entry(List<JournalLine> lines) {
    return new JournalEntry(
        books.practice,
        EntryKind.CHARGE,
        Books.DAY,
        new Source(SourceType.ENCOUNTER, UUID.randomUUID(), 1),
        null,
        null,
        lines);
  }

  private long deadlocks() {
    return database
        .sql("select deadlocks from pg_stat_database where datname = current_database()")
        .query(Long.class)
        .single();
  }
}
