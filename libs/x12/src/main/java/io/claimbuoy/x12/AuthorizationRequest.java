package io.claimbuoy.x12;

import java.time.LocalDate;
import java.util.List;

public record AuthorizationRequest(
    String payerName,
    String payerId,
    String providerName,
    String npi,
    Performer performer,
    String trace,
    String memberId,
    Claim.Person subscriber,
    Claim.Person patient,
    boolean urgent,
    List<Service> services) {

  public record Performer(String lastName, String firstName, String npi) {}

  public record Service(String code, int units, LocalDate from, LocalDate to) {}

  public AuthorizationRequest {
    services = List.copyOf(services);
  }

  @Override
  public String toString() {
    return "AuthorizationRequest[trace=" + trace + ", services=" + services.size() + "]";
  }
}
