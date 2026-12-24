package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.x12.X12Event.InterchangeEnd;
import io.claimbuoy.x12.X12Event.InterchangeStart;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

class ReaderFuzzTest {
  private static final int FILES = 20_000;
  private static final byte[] TELLING =
      "*:^~\r\n \0-.0123456789ABCEHILMNPRSTVZ".getBytes(StandardCharsets.US_ASCII);
  private final long seed = Long.getLong("cb.seed", 20261224L);

  @Test
  @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
  void noMutatedFileBreaksTheReader() {
    List<byte[]> originals =
        List.of(
            bytes(Samples.write(Samples.file(Samples.childClaim(), Samples.ownClaim()))),
            bytes(
                Remits.file(
                    "60", Remits.SIMPLE, new String[] {"PLB*9000000015*20261231*WO:ZZ1*20"})),
            bytes(AnswersTest.claimAnswer("HL*4*3*PT")),
            bytes(
                Interchange.syntaxAnswer()
                    .with(
                        "AK1*HC*7*005010X222A1",
                        "AK2*837*0001",
                        "IK3*CLM*22**8",
                        "IK4*2*782*1",
                        "IK5*R*5",
                        "AK9*R*1*1*0")
                    .text()));
    long refused =
        IntStream.range(0, FILES)
            .parallel()
            .filter(i -> refused(seed + i, originals.get(i % originals.size())))
            .count();
    assertThat(refused).isBetween(FILES / 2L, FILES - 1L);
  }

  private static boolean refused(long seed, byte[] original) {
    byte[] file = mutate(new Random(seed), original);
    List<X12Event> events;
    try {
      events = Samples.read(file);
    } catch (RuntimeException | Error e) {
      throw new AssertionError(
          "seed %d: %s".formatted(seed, new String(file, StandardCharsets.ISO_8859_1)), e);
    }
    List<InterchangeEnd> ends = Samples.only(events, InterchangeEnd.class);
    assertThat(ends)
        .as("seed %d", seed)
        .hasSameSizeAs(Samples.only(events, InterchangeStart.class));
    return ends.stream().noneMatch(InterchangeEnd::accepted)
        || !Samples.only(events, Issue.class).isEmpty();
  }

  private static byte[] mutate(Random random, byte[] original) {
    byte[] file = original.clone();
    int least = random.nextInt(8) == 0 ? 0 : 106;
    for (int times = random.nextInt(1, 5); times > 0 && file.length > least + 1; times--) {
      int at = random.nextInt(least, file.length);
      int length = Math.min(random.nextInt(1, 40), file.length - at);
      file =
          switch (random.nextInt(5)) {
            case 0 -> set(file, at, (byte) random.nextInt(256));
            case 1 -> set(file, at, TELLING[random.nextInt(TELLING.length)]);
            case 2 ->
                join(Arrays.copyOf(file, at), Arrays.copyOfRange(file, at + length, file.length));
            case 3 ->
                join(Arrays.copyOf(file, at + length), Arrays.copyOfRange(file, at, file.length));
            default -> random.nextInt(4) == 0 ? Arrays.copyOf(file, at) : set(file, at, (byte) '~');
          };
    }
    return file;
  }

  private static byte[] set(byte[] file, int at, byte value) {
    file[at] = value;
    return file;
  }

  private static byte[] join(byte[] first, byte[] second) {
    byte[] joined = Arrays.copyOf(first, first.length + second.length);
    System.arraycopy(second, 0, joined, first.length, second.length);
    return joined;
  }

  private static byte[] bytes(String text) {
    return text.getBytes(StandardCharsets.US_ASCII);
  }
}
