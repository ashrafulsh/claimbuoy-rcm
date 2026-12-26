package io.claimbuoy.edi;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public final class ClaimAnswerFile {

  private static final String HEAD =
      """
      ST*277*0001*005010X214~
      BHT*0085*08*ZZREF*20261226*1015*TH~
      HL*1**20*1~
      NM1*PR*2*ZORBLATT MUTUAL*****PI*ZZPAY01~
      TRN*1*ZZR1~
      HL*2*1*21*1~
      NM1*41*2*QUILLFEATHER BILLING*****46*CLAIMBUOY~
      TRN*2*ZZBATCH~
      STC*ZZA1:ZZS02:PR*20261226*WQ*150~
      HL*3*2*19*1~
      NM1*85*2*QUILLFEATHER FAMILY PRACTICE*****XX*9000000015~
      """;

  private ClaimAnswerFile() {}

  public static byte[] of(int number, String... claims) {
    return under(number, 3, List.of(claims));
  }

  static byte[] under(int number, int parent, List<String> claims) {
    String levels =
        IntStream.range(0, claims.size())
            .mapToObj(
                at ->
                    "HL*%d*%d*PT~\nNM1*QC*1*TESTERSON*WOBBLE****MI*ZZM01~\n%s"
                        .formatted(at + 4, parent, claims.get(at)))
            .collect(Collectors.joining());
    String set = HEAD + levels;
    return Desk.envelope(
        number,
        false,
        "HN",
        "005010X214",
        set + "SE*%d*0001~\n".formatted(set.split("~\\s*").length + 1));
  }

  public static String accepted(String pcn) {
    return about(pcn, "ZZA2:ZZS02");
  }

  static String acceptedByPayer(String pcn, String payerNumber) {
    return about(pcn, "ZZA2:ZZS02") + "REF*1K*" + payerNumber + "~\n";
  }

  public static String rejected(String pcn) {
    return about(pcn, "ZZA3:ZZS01:IL");
  }

  static String about(String pcn, String status) {
    return "TRN*2*%s~\nSTC*%s*20261226*WQ*150~\n".formatted(pcn, status);
  }
}
