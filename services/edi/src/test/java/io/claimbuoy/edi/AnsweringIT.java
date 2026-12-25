package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest
@ContextConfiguration(initializers = EdiServices.class)
@Import(Desk.class)
class AnsweringIT {

  private static final String PAYMENT =
      """
      ST*835*0001*005010X221A1~
      BPR*I*0*C*NON************20261225~
      TRN*1*ZZTRACE1*1999999999~
      N1*PR*INVENTED PAYER~
      N1*PE*INVENTED CLINIC*XX*9000000015~
      SE*6*0001~
      """;

  @Autowired private Desk desk;
  @Autowired private JdbcClient database;

  private Office office;

  @BeforeEach
  void openAnOffice() {
    office = desk.open();
  }

  @Test
  void aPaymentFileGetsASyntaxAnswerThatThePartnerCanMatch() {
    office.mailbox().offer("a", Desk.envelope(7, false, "HP", "005010X221A1", PAYMENT));

    desk.poll(office);
    desk.untilRead(office);
    desk.poll(office);

    assertThat(office.mailbox().stored).hasSize(1);
    assertThat(new String(office.mailbox().stored.get("000000001"), US_ASCII))
        .contains("*ZZ*CLAIMBUOY      *ZZ*PAYERSIM       *")
        .contains("ST*999*000000001*005010X231A1~")
        .contains("AK1*HP*5*005010X221A1~")
        .contains("AK2*835*0001");
  }

  @Test
  void twoPartnersWithTheSameIdsCountForThemselves() {
    Office other = desk.open(office.tenant());
    for (Office one : List.of(office, other)) {
      one.mailbox().offer("a", Desk.envelope(7, true, "HP", "005010X221A1", PAYMENT));
      desk.poll(one);
      desk.untilRead(one);
      desk.poll(one);
    }

    assertThat(desk.states(office)).doesNotContain("QUARANTINED");
    assertThat(office.mailbox().stored).containsOnlyKeys("000000001", "000000002");
    assertThat(other.mailbox().stored).containsOnlyKeys("000000001", "000000002");
  }

  @Test
  void aBrokenEnvelopeThatAsksIsRefusedOnce() {
    office
        .mailbox()
        .offer(
            "a",
            new String(Desk.answer(7, "0001", true), US_ASCII)
                .replace("IEA*1*000000007", "IEA*1*000000008")
                .getBytes(US_ASCII));

    desk.poll(office);
    desk.untilRead(office);
    desk.poll(office);

    assertThat(desk.states(office)).containsExactly("QUARANTINED", "SENT");
    assertThat(new String(office.mailbox().stored.get("000000001"), US_ASCII))
        .contains("TA1*000000007*261225*1015*R*");
  }

  @Test
  void anAnswerWithoutARequestIsNotAnswered() {
    office.mailbox().offer("a", Desk.answer(7, "0001"));

    desk.poll(office);
    desk.untilRead(office);

    assertThat(desk.states(office)).containsExactly("PROCESSED");
  }

  @Test
  void anAnswerFindsWhatItIsAbout() {
    office.mailbox().offer("a", Desk.envelope(7, true, "HP", "005010X221A1", PAYMENT));
    desk.poll(office);
    desk.untilRead(office);
    desk.poll(office);

    office.mailbox().offer("b", about(8, "TA1*000000001*261225*1015*A*000~\n"));
    office.mailbox().offer("c", about(9, "TA1*000000999*261225*1015*R*001~\n"));
    desk.poll(office);
    desk.untilRead(office);

    List<Boolean> matched =
        desk.read(
            office,
            () ->
                database
                    .sql(
                        """
                        select about_interchange_id is not null from ack_result
                         order by about_control_no
                        """)
                    .query(Boolean.class)
                    .list());
    assertThat(matched).containsExactly(true, false);
  }

  private static byte[] about(int number, String answer) {
    String envelope = new String(Desk.answer(number, "0001"), US_ASCII);
    int start = envelope.indexOf("GS*");
    return (envelope.substring(0, start) + answer + "IEA*0*%09d~\n".formatted(number))
        .getBytes(US_ASCII);
  }
}
