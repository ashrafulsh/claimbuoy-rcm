package io.claimbuoy.billing.domain;

import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.domain.Npi.Fault;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class NpiTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "9000000015",
        "9000000023",
        "9000000031",
        "9000000049",
        "9000000056",
        "9000000064",
        "1234567893"
      })
  void rightCheckDigitPassesInADemoTenant(String npi) {
    assertThat(Npi.fault(npi, true)).isNull();
  }

  @ParameterizedTest
  @ValueSource(strings = {"9000000014", "9000000016", "1234567890", "9000000051"})
  void wrongCheckDigitIsNamed(String npi) {
    assertThat(Npi.fault(npi, true)).isEqualTo(Fault.CHECK_DIGIT);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {"900000001", "90000000150", "900000001A", " 900000015", "٩٠٠٠٠٠٠٠١٥"})
  void otherFormsAreRefused(String npi) {
    assertThat(Npi.fault(npi, true)).isEqualTo(Fault.FORM);
  }

  @Test
  void inventedNumbersWorkOnlyInADemoTenant() {
    assertThat(Npi.fault("9000000015", false)).isEqualTo(Fault.INVENTED);
    assertThat(Npi.fault("1234567893", false)).isNull();
  }
}
