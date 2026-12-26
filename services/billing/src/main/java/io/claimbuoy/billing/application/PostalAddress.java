package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Patient.Address;
import io.claimbuoy.platform.web.Faults;
import java.util.regex.Pattern;

final class PostalAddress {

  private static final Pattern STATE = Pattern.compile("[A-Z]{2}");
  private static final Pattern POSTAL_CODE = Pattern.compile("[0-9]{5}([0-9]{4})?");

  private PostalAddress() {}

  static Faults check(Faults faults, Address address, String at) {
    faults.text(address.line1(), at + "/line1", 1, 55);
    if (address.line2() != null) {
      faults.text(address.line2(), at + "/line2", 1, 55);
    }
    return faults
        .text(address.city(), at + "/city", 1, 30)
        .matches(address.state(), STATE, at + "/state", "Write 2 capital letters.")
        .matches(address.postalCode(), POSTAL_CODE, at + "/postalCode", "Write 5 or 9 digits.");
  }
}
