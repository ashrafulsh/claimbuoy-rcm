package io.claimbuoy.edi;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.edi.Desk.Office;
import io.claimbuoy.edi.application.PartnerStore;
import io.claimbuoy.edi.application.PartnerStore.Counter;
import io.claimbuoy.edi.domain.ControlNumbers;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;

@SpringBootTest
@ContextConfiguration(initializers = EdiServices.class)
@Import(Desk.class)
class ControlCounterIT {

  @Autowired private Desk desk;
  @Autowired private PartnerStore partners;
  @Autowired private JdbcClient database;

  @Test
  void parallelNumbersAreUnique() {
    Office office = desk.open();
    List<Integer> taken = new CopyOnWriteArrayList<>();

    IntakeIT.together(
        10, () -> IntStream.range(0, 50).forEach(one -> taken.add(take(office, 1).at(0))));

    assertThat(taken)
        .containsExactlyInAnyOrderElementsOf(IntStream.rangeClosed(1, 500).boxed().toList());
  }

  @Test
  void wrapsAfterMaximum() {
    Office office = desk.open();
    take(office, 1);
    desk.read(office, () -> database.sql("update control_counter set last = 999999998").update());

    ControlNumbers numbers = take(office, 3);

    assertThat(List.of(numbers.at(0), numbers.at(1), numbers.at(2)))
        .containsExactly(999_999_999, 1, 2);
    assertThat(take(office, 1).at(0)).isEqualTo(3);
  }

  @Test
  void eachPartnerAndKindCountsForItself() {
    Office one = desk.open();
    Office other = desk.open(one.tenant());

    take(one, 5);

    assertThat(take(other, 1).at(0)).isEqualTo(1);
    assertThat(desk.read(one, () -> partners.take(one.partner(), Counter.GS, 1)).at(0))
        .isEqualTo(1);
  }

  private ControlNumbers take(Office office, int count) {
    return desk.read(office, () -> partners.take(office.partner(), Counter.ISA, count));
  }
}
