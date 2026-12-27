package io.claimbuoy.edi;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public final class RemitFile {

  public static final String[] SIMPLE = {
    "CLP*PCN1*1*150*80*20*12*ZZICN1",
    "NM1*QC*1*TESTERSON*WOBBLE****MI*ZZM01",
    "SVC*HC:ZZ101:Z1*150*80**1",
    "DTM*472*20261201",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ003*20",
    "REF*6R*L1"
  };
  public static final String[] TWO_LINES = {
    "CLP*PCN2*1*240*140*20*12*ZZICN2",
    "SVC*HC:ZZ101*150*80**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ002*20",
    "SVC*HC:ZZ102*90*60**1",
    "CAS*CO*ZZ001*30"
  };
  public static final String[] CLAIM_LEVEL = {
    "CLP*PCN3*1*240*130*20*12*ZZICN3",
    "CAS*CO*ZZ001*10",
    "SVC*HC:ZZ101*150*80**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ002*20",
    "SVC*HC:ZZ102*90*60**1",
    "CAS*CO*ZZ001*30"
  };
  public static final String[] REVERSAL = {
    "CLP*PCN1*22*-150*-80*-20*12*ZZICN1",
    "SVC*HC:ZZ101:Z1*-150*-80**-1",
    "CAS*CO*ZZ001*-50",
    "CAS*PR*ZZ003*-20",
    "REF*6R*L1"
  };
  public static final String[] REVERSAL_WITHOUT_PATIENT = {
    "CLP*PCN1*22*-150*-80**12*ZZICN1",
    "SVC*HC:ZZ101:Z1*-150*-80**-1",
    "CAS*CO*ZZ001*-50",
    "REF*6R*L1"
  };
  public static final String[] CORRECTION = {
    "CLP*PCN1*1*150*60*40*12*ZZICN1B",
    "SVC*HC:ZZ101*150*60**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ003*40"
  };
  public static final String[] CORRECTED_TO_ZERO = {
    "CLP*PCN1*1*150*0*100*12*ZZICN1B",
    "SVC*HC:ZZ101*150*0**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ003*100"
  };
  public static final String[] SECONDARY = {
    "CLP*PCN9*2*150*10**12*ZZICN9", "SVC*HC:ZZ101*150*10**1", "CAS*OA*ZZ020*130", "CAS*CO*ZZ001*10"
  };
  public static final String[] DENIAL = {
    "CLP*PCN1*4*150*0**12*ZZICN1", "SVC*HC:ZZ101*150*0**0", "CAS*CO*ZZ010*150"
  };
  public static final String[] DENIAL_REVERSED = {
    "CLP*PCN1*22*-150*0**12*ZZICN1", "SVC*HC:ZZ101*-150*0**0", "CAS*CO*ZZ010*-150"
  };
  public static final String[] HELD = {
    "CLP*PCN18*1*150*75*20*12*ZZICN18",
    "SVC*HC:ZZ101*150*75**1",
    "CAS*CO*ZZ001*50",
    "CAS*PR*ZZ003*20"
  };

  public static final String PAYEE = "9000000015";
  public static final String PAYER = "ZZPAY01";

  private String trace = "ZZEFT1";
  private String payee = PAYEE;
  private String payer = PAYER;
  private String date = "20261222";
  private final List<String> sets = new ArrayList<>();

  public static RemitFile file() {
    return new RemitFile();
  }

  public static byte[] of(int number, String paid, String[]... parts) {
    return file().pays(paid, parts).at(number);
  }

  public static String[] entries(String... pairs) {
    return Arrays.stream(pairs).map("PLB*9000000015*20261231*"::concat).toArray(String[]::new);
  }

  public static String[] claim(String pcn, String... changes) {
    return Arrays.stream(SIMPLE)
        .map(segment -> segment.replace("PCN1*", pcn + "*").replace("ZZICN1", "ZZICN" + pcn))
        .map(segment -> changed(segment, changes))
        .toArray(String[]::new);
  }

  public static String[] changed(String[] segments, String... changes) {
    return Arrays.stream(segments).map(segment -> changed(segment, changes)).toArray(String[]::new);
  }

  private static String changed(String segment, String... changes) {
    String changed = segment;
    for (int at = 0; at < changes.length; at += 2) {
      changed = changed.replace(changes[at], changes[at + 1]);
    }
    return changed;
  }

  public RemitFile trace(String number) {
    trace = number;
    return this;
  }

  public RemitFile payee(String npi) {
    payee = npi;
    return this;
  }

  public RemitFile payer(String code) {
    payer = code;
    return this;
  }

  public RemitFile date(String day) {
    date = day;
    return this;
  }

  public RemitFile pays(String paid, String[]... parts) {
    String control = "%04d".formatted(sets.size() + 1);
    List<String> segments =
        new ArrayList<>(
            List.of(
                "ST*835*" + control + "*005010X221A1",
                "BPR*I*%s*C*ACH*CCP*01*999999999*DA*123*1009999999**01*999999999*DA*1*%s"
                    .formatted(paid, date),
                "TRN*1*" + trace + "*1009999999",
                "N1*PR*ZORBLATT MUTUAL"));
    if (!payer.isEmpty()) {
      segments.add("REF*2U*" + payer);
    }
    segments.add("N1*PE*QUILLFEATHER FAMILY PRACTICE*XX*" + payee);
    segments.add("LX*1");
    Arrays.stream(parts).flatMap(Stream::of).forEach(segments::add);
    segments.add("SE*%d*%s".formatted(segments.size() + 1, control));
    sets.add(String.join("~\n", segments) + "~\n");
    return this;
  }

  public byte[] at(int number) {
    return Desk.envelope(number, false, "HP", "005010X221A1", String.join("", sets), sets.size());
  }
}
