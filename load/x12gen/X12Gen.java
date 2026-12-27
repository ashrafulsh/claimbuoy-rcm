import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

public final class X12Gen {

  private static final long LARGEST = 50L * 1024 * 1024;
  private static final int CHARGE = 15_000;
  private static final int WRITTEN_OFF = 5_000;

  private final OutputStream out;
  private long bytes;
  private int segments;

  private X12Gen(OutputStream out) {
    this.out = out;
  }

  public static void main(String[] args) throws IOException {
    if (args.length == 1 && args[0].equals("check")) {
      check();
      return;
    }
    if (args.length != 5) {
      System.err.println(
          "usage: java load/x12gen/X12Gen.java check | <claims> <payer code> <payee npi> <control number> <prefix of our numbers>");
      System.exit(64);
    }
    try (OutputStream out = new java.io.BufferedOutputStream(System.out, 1 << 16)) {
      new X12Gen(out).write(Integer.parseInt(args[0]), args[1], args[2], Integer.parseInt(args[3]), args[4]);
    }
  }

  private void write(int claims, String payer, String payee, int control, String prefix)
      throws IOException {
    if (claims < 1 || claims > 999_999 || prefix.length() > 14) {
      throw new IllegalArgumentException("1 to 999,999 claims, and a prefix of 14 letters at most");
    }
    LocalDateTime now = LocalDateTime.now();
    String day = DateTimeFormatter.ofPattern("uuuuMMdd").format(now);
    String time = DateTimeFormatter.ofPattern("HHmm").format(now);
    segment("ISA*00*          *00*          *ZZ*%-15s*ZZ*%-15s*%s*%s*^*00501*%09d*0*T*:"
        .formatted("PAYERSIM", "CLAIMBUOY", day.substring(2), time, control));
    segment("GS*HP*PAYERSIM*CLAIMBUOY*%s*%s*1*X*005010X221A1".formatted(day, time));
    segments = 0;
    segment("ST*835*0001*005010X221A1");
    long total = 0;
    for (int claim = 1; claim <= claims; claim++) {
      total += paid(claim);
    }
    segment("BPR*I*%s*C*ACH*CCP*01*999999999*DA*123*1009999999**01*999999999*DA*1*%s"
        .formatted(dollars(total), day));
    segment("TRN*1*ZZL%09d*1009999999".formatted(control));
    segment("N1*PR*LOAD PAYER");
    segment("REF*2U*" + payer);
    segment("N1*PE*LOAD PRACTICE*XX*" + payee);
    segment("LX*1");
    for (int claim = 1; claim <= claims; claim++) {
      String paid = dollars(paid(claim));
      String patient = dollars(CHARGE - WRITTEN_OFF - paid(claim));
      segment("CLP*%s%06d*1*150.00*%s*%s*12*L%d".formatted(prefix, claim, paid, patient, claim));
      segment("NM1*QC*1*LOADSON*ANY****MI*ZZM%07d".formatted(claim));
      segment("SVC*HC:ZZ101*150.00*%s**1".formatted(paid));
      segment("CAS*CO*ZZ001*50.00");
      segment("CAS*PR*ZZ003*" + patient);
    }
    segment("SE*%d*0001".formatted(segments + 1));
    segment("GE*1*1");
    segment("IEA*1*%09d".formatted(control));
  }

  private static int paid(int claim) {
    return 8_000 + claim % 100;
  }

  private static String dollars(long cents) {
    return BigDecimal.valueOf(cents, 2).toPlainString();
  }

  private void segment(String text) throws IOException {
    byte[] line = (text + "~\n").getBytes(StandardCharsets.US_ASCII);
    bytes += line.length;
    if (bytes > LARGEST) {
      throw new IllegalStateException("The file passes 50 MB, which ClaimBuoy does not take.");
    }
    out.write(line);
    segments++;
  }

  private static void check() throws IOException {
    ByteArrayOutputStream file = new ByteArrayOutputStream();
    new X12Gen(file).write(1_000, "ZZPAY01", "9000000015", 7, "LOAD");
    int claims = 0;
    int counted = 0;
    BigDecimal paid = BigDecimal.ZERO;
    BigDecimal declared = null;
    int said = 0;
    BufferedReader lines =
        new BufferedReader(
            new InputStreamReader(
                new ByteArrayInputStream(file.toByteArray()), StandardCharsets.US_ASCII));
    for (String line = lines.readLine(); line != null; line = lines.readLine()) {
      String[] parts = line.substring(0, line.length() - 1).split("\\*", -1);
      if (!parts[0].matches("ISA|GS|GE|IEA")) {
        counted++;
      }
      switch (parts[0]) {
        case "BPR" -> declared = new BigDecimal(parts[2]);
        case "SE" -> said = Integer.parseInt(parts[1]);
        case "CLP" -> {
          claims++;
          paid = paid.add(new BigDecimal(parts[4]));
          if (new BigDecimal(parts[3]).subtract(new BigDecimal("50.00")).subtract(new BigDecimal(parts[5])).compareTo(new BigDecimal(parts[4])) != 0) {
            throw new IllegalStateException("claim " + claims + " does not add up");
          }
        }
        default -> {}
      }
    }
    if (claims != 1_000 || !paid.equals(declared) || said != counted) {
      throw new IllegalStateException(claims + " claims, paid " + paid + " of " + declared + ", " + counted + " of " + said + " segments");
    }
    System.out.println("x12gen: 1000 claims, paid " + paid + " = declared");
  }
}
