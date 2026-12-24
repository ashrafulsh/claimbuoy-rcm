package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.x12.X12Event.InterchangeEnd;
import io.claimbuoy.x12.X12Event.RemitClaim;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Enumeration;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReaderMemoryTest {
  private static final int CLAIMS = 200_000;

  @Test
  void readsAHugeRemittanceInASmallHeap(@TempDir Path folder) throws Exception {
    Path file = folder.resolve("huge.txt");
    try (InputStream in = Main.file()) {
      Files.copy(in, file);
    }
    Process process =
        new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Xmx256m",
                "-cp",
                System.getProperty("java.class.path"),
                Main.class.getName(),
                file.toString())
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start();

    boolean ended = process.waitFor(60, TimeUnit.SECONDS);
    if (!ended) {
      process.destroyForcibly();
    }
    String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

    System.out.println("reader memory: " + output.strip());
    assertThat(ended).as("within 60 s").isTrue();
    assertThat(process.exitValue()).isZero();
    assertThat(output).startsWith("claims=200000 cents=1600000000 accepted=true issues=0 ");
  }

  static final class Main {
    private long claims;
    private long cents;
    private long issues;
    private boolean accepted;

    public static void main(String[] args) throws IOException {
      Main main = new Main();
      long start = System.nanoTime();
      try (InputStream in = Files.newInputStream(Path.of(args[0]))) {
        new X12Reader().read(in, main::on);
      }
      long millis = (System.nanoTime() - start) / 1_000_000;
      Runtime runtime = Runtime.getRuntime();
      System.out.printf(
          "claims=%d cents=%d accepted=%b issues=%d millis=%d usedMiB=%d%n",
          main.claims,
          main.cents,
          main.accepted,
          main.issues,
          millis,
          (runtime.totalMemory() - runtime.freeMemory()) >> 20);
    }

    private void on(X12Event event) {
      switch (event) {
        case RemitClaim claim -> {
          claims++;
          cents += claim.paidCents();
        }
        case Issue issue -> issues++;
        case InterchangeEnd end -> accepted = end.accepted();
        default -> {}
      }
    }

    private static InputStream file() {
      String whole = X12ReaderTest.recount(Remits.file("16000000", new String[] {"CLAIMS"}));
      int at = whole.indexOf("CLAIMS~");
      String head = whole.substring(0, at);
      long segments =
          head.substring(head.indexOf("~ST*") + 1).chars().filter(c -> c == '~').count();
      String tail =
          whole.substring(at + 7).replaceFirst("SE\\*\\d+", "SE*" + (segments + 1 + CLAIMS * 6L));
      Iterator<InputStream> parts =
          IntStream.rangeClosed(-1, CLAIMS)
              .mapToObj(i -> i < 0 ? head : i == CLAIMS ? tail : claim(i))
              .map(text -> text.getBytes(StandardCharsets.US_ASCII))
              .<InputStream>map(ByteArrayInputStream::new)
              .iterator();
      return new SequenceInputStream(enumeration(parts));
    }

    private static String claim(int number) {
      return ("CLP*PCN%07d*1*150*80*20*12*ZZICN%07d~NM1*QC*1*ZZDEMO*PATIENT~SVC*HC:ZZ101*150*80**1~"
              + "DTM*472*20261201~CAS*CO*ZZ001*50~CAS*PR*ZZ003*20~")
          .formatted(number, number);
    }

    private static Enumeration<InputStream> enumeration(Iterator<InputStream> parts) {
      return new Enumeration<>() {
        @Override
        public boolean hasMoreElements() {
          return parts.hasNext();
        }

        @Override
        public InputStream nextElement() {
          return parts.next();
        }
      };
    }
  }
}
