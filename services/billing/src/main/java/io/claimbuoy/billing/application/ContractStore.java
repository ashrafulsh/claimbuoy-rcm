package io.claimbuoy.billing.application;

import io.claimbuoy.billing.domain.Contract;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.pricing.PriceTerms;
import io.claimbuoy.billing.domain.pricing.Term;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public interface ContractStore {

  record Content(String name, Days effective, List<BigDecimal> reductions, List<Term> terms) {}

  record InForce(PriceTerms terms, Set<UUID> schedules) {}

  record GivenWay(UUID id, Days before, Days after, Contract.Status status) {}

  UUID add(UUID practice, UUID payer, Content content);

  Optional<Contract> find(UUID id);

  void save(UUID id, int revision, Content content);

  List<Contract.Head> before(UUID practice, UUID payer, UUID last, int most);

  void lock(UUID practice, UUID payer);

  boolean wouldSplitAnother(UUID id);

  List<GivenWay> giveWayTo(UUID id);

  void activate(UUID id, int revision);

  void end(UUID id, int revision, LocalDate last);

  Optional<InForce> inForce(UUID practice, UUID payer, LocalDate on);
}
