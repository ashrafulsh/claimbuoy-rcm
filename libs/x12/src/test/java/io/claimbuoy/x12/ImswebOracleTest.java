package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;

import com.imsweb.x12.reader.X12Reader.FileType;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class ImswebOracleTest {
  private static final String NO_PAYEE_REFERENCE = "REF in loop 1000B appears too many times";

  @Test
  void agreesOnClaims() throws IOException {
    String text = Samples.write(Samples.file(Samples.childClaim(), Samples.ownClaim()));

    assertThat(problems(FileType.ANSI837_5010_X222, text)).isEmpty();
    assertThat(problems(FileType.ANSI837_5010_X222, text.replace("NM1*QC*1*ZZDEMO", "NM1*QC*1*")))
        .isNotEmpty();
  }

  @Test
  void agreesOnRemits() throws IOException {
    String plain =
        Remits.file("60", Remits.SIMPLE, new String[] {"PLB*9000000015*20261231*WO:ZZ1*20"});
    String text =
        X12ReaderTest.recount(
            plain.replace("*9000000015~LX*1~", "*9000000015~REF*TJ*009999999~LX*1~"));

    assertThat(problems(FileType.ANSI835_5010_X221, text)).isEmpty();
    assertThat(problems(FileType.ANSI835_5010_X221, plain)).containsExactly(NO_PAYEE_REFERENCE);
    assertThat(problems(FileType.ANSI835_5010_X221, text.replace("TRN*1*ZZEFT1*1009999999~", "")))
        .isNotEmpty();
  }

  private static List<String> problems(FileType type, String text) throws IOException {
    var reader =
        new com.imsweb.x12.reader.X12Reader(
            type, new ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII)));
    return java.util.stream.Stream.concat(
            reader.getFatalErrors().stream(), reader.getErrors().stream())
        .toList();
  }
}
