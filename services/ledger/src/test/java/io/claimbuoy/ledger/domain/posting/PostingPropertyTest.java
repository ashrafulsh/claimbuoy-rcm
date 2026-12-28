package io.claimbuoy.ledger.domain.posting;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.ledger.domain.Account;
import io.claimbuoy.ledger.domain.JournalLine;
import io.claimbuoy.ledger.domain.posting.OurClaim.OurLine;
import io.claimbuoy.ledger.domain.posting.PaidClaim.Adjustment;
import io.claimbuoy.ledger.domain.posting.PaidClaim.PaidLine;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Booked;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Decided;
import io.claimbuoy.ledger.domain.posting.PostingPolicy.Outcome;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PostingPropertyTest {

  private static final int CLAIMS = 2_000;

  private record Case(OurClaim ours, PaidClaim paid) {}

  @Test
  void aBookedClaimBalancesAndItsCashIsWhatThePayerPaid() {
    int booked = 0;
    for (int seed = 0; seed < CLAIMS; seed++) {
      Case one = claim(seed);
      Outcome outcome =
          PostingPolicy.decide(
              one.paid(), one.ours(), Remits.ROLES, Account.ERA_CLEARING, UUID.randomUUID());
      if (outcome instanceof Booked done) {
        booked++;
        check(seed, one, done);
      }
    }
    assertThat(booked).isGreaterThan(CLAIMS / 2);
  }

  private static void check(int seed, Case one, Booked done) {
    assertThat(sum(done, null)).as("claim %d balances", seed).isZero();
    assertThat(sum(done, Account.ERA_CLEARING))
        .as("cash of claim %d", seed)
        .isEqualTo(one.paid().paidCents());
    OurClaim after = one.ours().after(done.decisions());
    assertThat(after.openCents())
        .as("open part of claim %d", seed)
        .isEqualTo(done.decisions().stream().mapToLong(Decided::deniedCents).sum());
    assertThat(after.lines())
        .as("lines of claim %d", seed)
        .allSatisfy(line -> assertThat(line.openCents()).isBetween(0L, line.chargeCents()));
  }

  private static long sum(Booked done, Account account) {
    return done.lines().stream()
        .filter(line -> account == null || line.account() == account)
        .mapToLong(JournalLine::cents)
        .sum();
  }

  private static Case claim(int seed) {
    Random chance = new Random(seed);
    List<OurLine> ours = new ArrayList<>();
    List<PaidLine> paid = new ArrayList<>();
    long open = 0;
    for (int no = 1 + chance.nextInt(5); no > 0; no--) {
      OurLine line = Remits.ours(no, "ZZ10" + no, 1 + chance.nextInt(500_000));
      PaidLine answer = answer(chance, line);
      ours.add(line);
      paid.add(answer);
      open += answer.paidCents();
    }
    long whole = chance.nextBoolean() ? 0 : chance.nextLong(open / 2 + 1);
    return new Case(
        Remits.claim(ours.toArray(OurLine[]::new)),
        Remits.answer(
            List.of(Remits.adjustment("CO", "ZZ001", whole)), paid.toArray(PaidLine[]::new)));
  }

  static PaidLine answer(Random chance, OurLine line) {
    List<Adjustment> adjustments = new ArrayList<>();
    long left = line.chargeCents();
    for (String[] code :
        List.of(
            new String[] {"CO", "ZZ001"},
            new String[] {"PR", "ZZ003"},
            new String[] {"CO", "ZZ253"},
            new String[] {"CO", "ZZ010"})) {
      long part = chance.nextInt(3) == 0 ? 0 : chance.nextLong(left + 1);
      adjustments.add(Remits.adjustment(code[0], code[1], part));
      left -= part;
    }
    return Remits.paid(line, left, adjustments.toArray(Adjustment[]::new));
  }
}
