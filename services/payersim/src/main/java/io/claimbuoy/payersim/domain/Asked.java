package io.claimbuoy.payersim.domain;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;

public record Asked(String trace, String memberId, List<Service> services) {

  public record Service(String code, int units, LocalDate first, LocalDate last) {}

  private static final int MOST_SERVICES = 50;
  private static final int LONGEST_TRACE = 50;
  private static final int LONGEST_MEMBER = 80;
  private static final int LONGEST_CODE = 20;

  public Asked {
    services = List.copyOf(services);
  }

  public boolean isWhole() {
    return fits(trace, LONGEST_TRACE)
        && fits(memberId, LONGEST_MEMBER)
        && !services.isEmpty()
        && services.size() <= MOST_SERVICES
        && services.stream()
            .allMatch(
                one ->
                    fits(one.code(), LONGEST_CODE)
                        && one.units() > 0
                        && !one.last().isBefore(one.first()));
  }

  private static boolean fits(String text, int most) {
    return !text.isBlank() && text.length() <= most;
  }

  public String summary() {
    return services.stream()
        .map(one -> one.code() + " x " + one.units())
        .collect(Collectors.joining(", "));
  }

  @Override
  public String toString() {
    return "Asked[" + trace + "]";
  }
}
