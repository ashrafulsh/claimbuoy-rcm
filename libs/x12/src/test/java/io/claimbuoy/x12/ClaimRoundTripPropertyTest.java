package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.x12.Claim.Address;
import io.claimbuoy.x12.Claim.Coverage;
import io.claimbuoy.x12.Claim.Dependent;
import io.claimbuoy.x12.Claim.Frequency;
import io.claimbuoy.x12.Claim.Line;
import io.claimbuoy.x12.Claim.Person;
import io.claimbuoy.x12.Claim.Provider;
import io.claimbuoy.x12.Claim.Rendering;
import io.claimbuoy.x12.X12Event.InterchangeEnd;
import io.claimbuoy.x12.X12Event.SubmittedClaim;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class ClaimRoundTripPropertyTest {
  private static final int CLAIMS = 2000;
  private static final String LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
  private static final String BASIC = LETTERS + " !\"&'()+,-./;?=";
  private final long seed = Long.getLong("cb.seed", 20261224L);
  private final Random random = new Random(seed);

  @Test
  void readsBackWhatItWrote() {
    int checked = 0;
    while (checked < CLAIMS) {
      List<Provider> providers = many(1, 3, this::provider);
      List<Claim> claims = many(1, 40, () -> claim(pick(providers)));

      List<X12Event> events =
          Samples.read(Samples.write(Samples.file(claims.toArray(Claim[]::new))));

      assertThat(Samples.only(events, SubmittedClaim.class).stream().map(SubmittedClaim::claim))
          .as("seed %d after %d claims", seed, checked)
          .containsExactlyElementsOf(claims);
      assertThat(Samples.issueTypes(events)).as("seed %d", seed).isEmpty();
      assertThat(Samples.only(events, InterchangeEnd.class))
          .containsExactly(new InterchangeEnd(41, true));
      checked += claims.size();
    }
  }

  private Claim claim(Provider provider) {
    boolean dependent = random.nextBoolean();
    List<String> diagnoses = many(1, 12, () -> code(1, 30));
    List<Line> lines = many(1, 8, () -> line(diagnoses.size()));
    return new Claim(
        provider,
        new Coverage(
            code(1, 1),
            maybe(() -> text(1, 50)),
            code(1, 2),
            code(2, 80),
            text(1, 60),
            code(2, 80)),
        person(!dependent),
        dependent ? new Dependent(person(true), code(2, 2)) : null,
        text(1, 38),
        lines.stream().mapToLong(Line::chargeCents).sum(),
        code(1, 2),
        Frequency.values()[random.nextInt(3)],
        maybe(() -> text(1, 50)),
        maybe(() -> text(1, 50)),
        diagnoses,
        random.nextBoolean()
            ? new Rendering(
                text(1, 60), maybe(() -> text(1, 35)), code(10, 10), maybe(() -> code(1, 50)))
            : null,
        lines);
  }

  private Line line(int diagnoses) {
    return new Line(
        text(1, 50),
        date(),
        code(1, 48),
        many(0, 4, () -> code(2, 2)),
        random.nextInt(5) == 0 ? 0 : random.nextLong(100_000_000L),
        random.nextInt(1, 1000),
        many(1, 4, () -> random.nextInt(diagnoses) + 1));
  }

  private Provider provider() {
    return new Provider(
        text(1, 60), code(10, 10), code(1, 50), maybe(() -> code(1, 50)), address());
  }

  private Person person(boolean complete) {
    return new Person(
        text(1, 60),
        maybe(() -> text(1, 35)),
        maybe(() -> text(1, 25)),
        complete ? date() : null,
        complete ? code(1, 1) : "",
        complete ? address() : null);
  }

  private Address address() {
    return new Address(text(1, 55), maybe(() -> text(1, 55)), text(2, 30), code(2, 2), code(3, 15));
  }

  private LocalDate date() {
    return LocalDate.of(1900, 1, 1).plusDays(random.nextInt(50_000));
  }

  private String text(int least, int most) {
    String inner = string(BASIC, random.nextInt(least, most + 1));
    return code(1, 1)
        + (inner.length() < 2 ? "" : inner.substring(2))
        + (inner.length() < 2 ? "" : code(1, 1));
  }

  private String code(int least, int most) {
    return string(LETTERS, random.nextInt(least, most + 1));
  }

  private String string(String alphabet, int length) {
    return IntStream.range(0, length)
        .collect(
            StringBuilder::new,
            (text, i) -> text.append(alphabet.charAt(random.nextInt(alphabet.length()))),
            StringBuilder::append)
        .toString();
  }

  private String maybe(Supplier<String> value) {
    return random.nextInt(3) == 0 ? "" : value.get();
  }

  private <T> T pick(List<T> values) {
    return values.get(random.nextInt(values.size()));
  }

  private <T> List<T> many(int least, int most, Supplier<T> value) {
    int count = random.nextInt(least, most + 1);
    List<T> values = new ArrayList<>(count);
    for (int i = 0; i < count; i++) {
      values.add(value.get());
    }
    return values;
  }
}
