package io.claimbuoy.edi.application;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.ClaimAnswerFile;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.edi.domain.Reading;
import io.claimbuoy.edi.domain.Reading.Answer;
import io.claimbuoy.edi.domain.Reading.ClaimAnswer;
import io.claimbuoy.edi.domain.Reading.ClaimStatus;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AckReaderTest {

  private static final LocalDate DAY = LocalDate.of(2026, 12, 26);
  private static final Partner.Details PARTNER =
      new Partner.Details(
          "Pebblebrook", List.of(), "CLAIMBUOY", "PAYERSIM", "", 60, Partner.Status.ACTIVE);
  private static final ClaimStatus TAKEN = new ClaimStatus("ZZA2", "ZZS02", "");
  private static final ClaimStatus REFUSED = new ClaimStatus("ZZA3", "ZZS01", "IL");

  @ParameterizedTest
  @ValueSource(strings = {"A*000", "E*025", "R*001"})
  void anEnvelopeIsAcceptedOrRejected(String verdict) throws IOException {
    String[] parts = verdict.split("\\*");

    Reading reading = read("", "TA1*000000001*261226*1015*%s~\n".formatted(verdict), 0);

    assertThat(reading.answers())
        .containsExactly(new Answer("TA1", 1, null, null, parts[0], List.of(parts[1])));
    assertThat(reading.issues()).isZero();
  }

  @Test
  void aSyntaxAnswerKeepsWhatIsWrongWithEachTransaction() throws IOException {
    Reading reading =
        read(
            """
            GS*FA*PAYERSIM*CLAIMBUOY*20261226*1015*5*X*005010X231A1~
            ST*999*0001*005010X231A1~
            AK1*HC*41*005010X222A1~
            AK2*837*000000001*005010X222A1~
            IK5*A~
            AK2*837*000000002*005010X222A1~
            IK3*CLM*22**8~
            IK4*2*782*1~
            IK3*NM1*8**3~
            IK5*R*5~
            AK9*P*2*2*1~
            SE*11*0001~
            GE*1*5~
            """,
            "",
            1);

    assertThat(reading.answers())
        .containsExactly(
            new Answer("999", 41, "837", "000000001", "A", List.of()),
            new Answer("999", 41, "837", "000000002", "R", List.of("CLM @22:2 1", "NM1 @8 3")));
  }

  @Test
  void eachClaimOfAnAnswerIsRead() throws IOException {
    Reading reading =
        read(
            ClaimAnswerFile.of(
                7,
                ClaimAnswerFile.accepted("ZZ1"),
                ClaimAnswerFile.accepted("ZZ2") + "REF*1K*ZZPAYER1~\n",
                ClaimAnswerFile.rejected("ZZ3")));

    assertThat(reading.claims())
        .containsExactly(
            new ClaimAnswer("ZZ1", null, DAY, List.of(TAKEN)),
            new ClaimAnswer("ZZ2", "ZZPAYER1", DAY, List.of(TAKEN)),
            new ClaimAnswer("ZZ3", null, DAY, List.of(REFUSED)));
    assertThat(reading.issues()).isZero();
  }

  @Test
  void aClaimThatIsAnsweredTwiceKeepsBothAnswers() throws IOException {
    Reading reading =
        read(
            ClaimAnswerFile.of(
                7,
                ClaimAnswerFile.accepted("ZZ1") + "REF*1K*ZZPAYER1~\n",
                ClaimAnswerFile.rejected("ZZ1"),
                ClaimAnswerFile.rejected("ZZ1")));

    assertThat(reading.claims())
        .containsExactly(new ClaimAnswer("ZZ1", "ZZPAYER1", DAY, List.of(TAKEN, REFUSED)));
  }

  @Test
  void smallLettersMeanTheSame() throws IOException {
    Reading reading =
        read(
            ClaimAnswerFile.of(
                7,
                ClaimAnswerFile.rejected("ZZ1")
                    .replace("ZZA3:ZZS01:IL", "zza3:zzs01:il")
                    .replace("ZZ1", "zz1")));

    assertThat(reading.claims())
        .containsExactly(new ClaimAnswer("ZZ1", null, DAY, List.of(REFUSED)));
  }

  @Test
  void anAnswerWithBrokenLevelsTellsNothingAboutAClaim() throws IOException {
    String broken =
        new String(
                ClaimAnswerFile.of(
                    7, ClaimAnswerFile.rejected("ZZ1"), ClaimAnswerFile.rejected("ZZ2")),
                US_ASCII)
            .replace("HL*5*3*PT", "HL*5*2*PT");

    Reading reading = read(broken.getBytes(US_ASCII));

    assertThat(reading.interchanges())
        .singleElement()
        .satisfies(
            one -> assertThat(one.sets()).extracting(Reading.Set::accepted).containsExactly(false));
    assertThat(reading.trouble(PARTNER, Set.of())).contains(RawFile.Reason.UNREADABLE);
    assertThat(reading.trouble(PARTNER, Set.of(RawFile.Reason.UNREADABLE))).isEmpty();
    assertThat(reading.claims()).isEmpty();
  }

  private static Reading read(String group, String envelopeAnswer, int groups) throws IOException {
    return read(
        """
        ISA*00*          *00*          *ZZ*PAYERSIM       *ZZ*CLAIMBUOY      *261226*1015*^*00501*000000007*0*T*:~
        %s%sIEA*%d*000000007~
        """
            .formatted(envelopeAnswer, group, groups)
            .getBytes(US_ASCII));
  }

  private static Reading read(byte[] file) throws IOException {
    return FileReading.of(new ByteArrayInputStream(file));
  }
}
