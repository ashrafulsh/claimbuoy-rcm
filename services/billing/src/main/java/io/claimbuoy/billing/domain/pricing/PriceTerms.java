package io.claimbuoy.billing.domain.pricing;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record PriceTerms(
    UUID contract, String name, int version, List<BigDecimal> reductions, List<Term> terms) {

  public PriceTerms {
    reductions = List.copyOf(reductions);
    terms = terms.stream().sorted(Comparator.comparingInt(Term::priority)).toList();
    if (reductions.isEmpty()) {
      throw new IllegalArgumentException("the first procedure needs a percent");
    }
  }

  public Set<UUID> schedules() {
    return terms.stream()
        .map(Term::method)
        .filter(Method.FeeSchedule.class::isInstance)
        .map(method -> ((Method.FeeSchedule) method).schedule())
        .collect(Collectors.toUnmodifiableSet());
  }

  Optional<Term> termFor(String code) {
    return terms.stream().filter(term -> term.codes().covers(code)).findFirst();
  }

  BigDecimal reductionAt(int rank) {
    return reductions.get(Math.min(rank, reductions.size() - 1));
  }
}
