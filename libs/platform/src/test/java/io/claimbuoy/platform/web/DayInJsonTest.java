package io.claimbuoy.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class DayInJsonTest {

  @Test
  void aNumberIsNotTakenForADay() {
    JsonMapper.Builder building = JsonMapper.builder();
    new WebAutoConfiguration().aDayIsNoNumber().customize(building);
    JsonMapper json = building.build();

    assertThat(json.readValue("\"2026-12-25\"", LocalDate.class)).isEqualTo("2026-12-25");
    assertThatThrownBy(() -> json.readValue("0", LocalDate.class))
        .isInstanceOf(JacksonException.class);
  }
}
