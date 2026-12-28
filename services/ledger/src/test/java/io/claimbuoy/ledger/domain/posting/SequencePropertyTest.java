package io.claimbuoy.ledger.domain.posting;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.Dimensions;
import io.claimbuoy.ledger.domain.EntryKind;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.LineUndo;
import io.claimbuoy.ledger.domain.Move;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Booked;
import io.claimbuoy.ledger.domain.posting.Reversal.Match;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class SequencePropertyTest {

  private static final int SEQUENCES = 10_000;
  private static final int STEPS = 12;
  private static final UUID NEXT_PAYER = UUID.randomUUID();

  private record Place(UUID line, Account account, UUID payer) {}

  private static final class Book {

    private final Random chance;
    private final OurClaim claim;
    private final List<JournalLine> journal = new ArrayList<>();
    private final List<Move> moves = new ArrayList<>();
    private PaidClaim standing;
    private List<JournalLine> booked = List.of();
    private int reversals;
    private int undone;

    Book(int seed) {
      chance = new Random(seed);
      claim =
          Remits.claim(
              IntStream.rangeClosed(1, 1 + chance.nextInt(3))
                  .mapToObj(no -> Remits.ours(no, "ZZ10" + no, 1 + chance.nextInt(500_000)))
                  .toArray(OurLine[]::new));
      charge();
    }

    private void charge() {
      claim
          .lines()
          .forEach(
              line ->
                  write(
                      List.of(
                          at(line, Account.AR_INSURANCE, Remits.PAYER, line.chargeCents()),
                          new JournalLine(Account.CHARGES, -line.chargeCents(), Dimensions.NONE))));
    }

    private JournalLine at(OurLine line, Account account, UUID payer, long cents) {
      return new JournalLine(
          account,
          cents,
          new Dimensions(
              line.chargeLine(),
              claim.encounter(),
              claim.id(),
              payer,
              claim.patientAccount(),
              null,
              line.serviceDate()));
    }

    private void write(List<JournalLine> lines) {
      assertThat(lines.stream().mapToLong(JournalLine::cents).sum()).isZero();
      journal.addAll(lines);
    }

    void step() {
      if (standing == null) {
        post();
      } else if (chance.nextInt(3) == 0) {
        takeBack();
      } else {
        move();
      }
    }

    private void post() {
      PaidClaim answer =
          Remits.answer(
              claim.lines().stream()
                  .map(line -> PostingPropertyTest.answer(chance, line))
                  .toArray(PaidLine[]::new));
      if (PostingPolicy.decide(answer, claim, Remits.ROLES, Account.ERA_CLEARING, UUID.randomUUID())
          instanceof Booked done) {
        write(done.lines());
        standing = answer;
        booked = done.lines();
      }
    }

    private void move() {
      OurLine line = claim.lines().get(chance.nextInt(claim.lines().size()));
      List<Map.Entry<Place, Long>> owed =
          balances().entrySet().stream()
              .filter(one -> line.chargeLine().equals(one.getKey().line()))
              .filter(one -> one.getValue() > 0)
              .filter(one -> isOwed(one.getKey()))
              .toList();
      if (owed.isEmpty()) {
        return;
      }
      Map.Entry<Place, Long> from = owed.get(chance.nextInt(owed.size()));
      long cents = 1 + chance.nextLong(from.getValue());
      Account account = from.getKey().account();
      UUID payer = account == Account.AR_INSURANCE ? from.getKey().payer() : Remits.PAYER;
      boolean isWriteOff = chance.nextInt(4) == 0;
      JournalLine to =
          isWriteOff
              ? at(line, Account.WRITE_OFF, payer, cents)
              : account == Account.AR_PATIENT || (chance.nextBoolean() && payer != NEXT_PAYER)
                  ? at(line, Account.AR_INSURANCE, NEXT_PAYER, cents)
                  : at(line, Account.AR_PATIENT, payer, cents);
      Move move =
          new Move(
              UUID.randomUUID(),
              isWriteOff ? EntryKind.WRITE_OFF : EntryKind.TRANSFER,
              line.chargeLine(),
              cents,
              List.of(at(line, account, payer, -cents), to));
      write(move.lines());
      moves.add(move);
    }

    void takeBack() {
      PaidClaim back = Remits.back(standing);
      assertThat(Reversal.compare(back, standing)).isEqualTo(Match.SAME);
      for (OurLine line : claim.lines()) {
        List<Move> newer =
            moves.stream().filter(one -> one.chargeLine().equals(line.chargeLine())).toList();
        List<Move> marked = LineUndo.of(line.chargeLine(), Remits.PAYER, booked, newer);
        assertThat(marked).doesNotHaveDuplicates();
        marked.forEach(one -> write(one.undone()));
        undone += marked.size();
      }
      moves.clear();
      List<JournalLine> mirrored = Reversal.mirror(booked, Account.ERA_CLEARING, UUID.randomUUID());
      assertThat(
              mirrored.stream()
                  .filter(line -> line.account() == Account.ERA_CLEARING)
                  .mapToLong(JournalLine::cents)
                  .sum())
          .isEqualTo(back.paidCents());
      write(mirrored);
      standing = null;
      booked = List.of();
      reversals++;
    }

    private Map<Place, Long> balances() {
      Map<Place, Long> sums = new HashMap<>();
      for (JournalLine line : journal) {
        sums.merge(
            new Place(
                line.about().chargeLine(),
                line.account(),
                line.account() == Account.AR_INSURANCE ? line.about().payer() : null),
            line.cents(),
            Math::addExact);
      }
      sums.values().removeIf(cents -> cents == 0);
      return sums;
    }

    void check(int seed) {
      Map<Place, Long> all = balances();
      assertThat(all.entrySet().stream().filter(one -> isOwed(one.getKey())))
          .as("no part of sequence %d is owed below zero", seed)
          .allSatisfy(one -> assertThat(one.getValue()).isPositive());
      if (standing == null) {
        assertThat(all).as("sequence %d is back at its charges", seed).isEqualTo(charged());
      }
    }

    private static boolean isOwed(Place place) {
      return place.account() == Account.AR_INSURANCE || place.account() == Account.AR_PATIENT;
    }

    private Map<Place, Long> charged() {
      Map<Place, Long> charged = new HashMap<>();
      long sum = 0;
      for (OurLine line : claim.lines()) {
        charged.put(
            new Place(line.chargeLine(), Account.AR_INSURANCE, Remits.PAYER), line.chargeCents());
        sum += line.chargeCents();
      }
      charged.put(new Place(null, Account.CHARGES, null), -sum);
      return charged;
    }
  }

  @Test
  void whateverIsTakenBackLeavesTheChargesAsTheyWere() {
    int reversals = 0;
    int undone = 0;
    for (int seed = 0; seed < SEQUENCES; seed++) {
      Book book = new Book(seed);
      for (int step = 0; step < STEPS; step++) {
        book.step();
        book.check(seed);
      }
      if (book.standing != null) {
        book.takeBack();
        book.check(seed);
      }
      reversals += book.reversals;
      undone += book.undone;
    }
    assertThat(reversals).isGreaterThan(SEQUENCES);
    assertThat(undone).isGreaterThan(SEQUENCES);
  }
}
