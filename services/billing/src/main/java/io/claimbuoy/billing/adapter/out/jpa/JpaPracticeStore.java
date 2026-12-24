package io.claimbuoy.billing.adapter.out.jpa;

import io.claimbuoy.billing.application.PracticeStore;
import io.claimbuoy.billing.domain.Practice;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Repository;

@Repository
class JpaPracticeStore implements PracticeStore {

  private final PracticeRepository practices;

  JpaPracticeStore(PracticeRepository practices) {
    this.practices = practices;
  }

  @Override
  public Practice add(String code, String name, String npi, String timeZone) {
    try {
      return practices
          .saveAndFlush(
              new PracticeEntity(TenantContext.require(), code).describe(name, npi, timeZone))
          .practice();
    } catch (DataIntegrityViolationException refused) {
      if (Problems.violates(refused, "practice_tenant_id_code_key")) {
        throw Problems.faults(
            "code-taken",
            "Another practice has this code.",
            List.of(new Problems.Fault("#/code", "Another practice has this code.")));
      }
      throw refused;
    }
  }

  @Override
  public Optional<Practice> find(UUID id) {
    return practices.findById(id).map(PracticeEntity::practice);
  }

  @Override
  public Practice save(Practice changed) {
    PracticeEntity entity =
        practices
            .findById(changed.id())
            .orElseThrow(Problems::notFound)
            .describe(changed.name(), changed.npi(), changed.timeZone())
            .turn(changed.status());
    return practices.saveAndFlush(entity).practice();
  }

  @Override
  public List<Practice> after(String code, int most) {
    return practices.findByCodeGreaterThanOrderByCode(code, Limit.of(most)).stream()
        .map(PracticeEntity::practice)
        .toList();
  }

  @Override
  public List<Practice> open() {
    return practices.findByStatusOrderByCode(Practice.Status.ACTIVE).stream()
        .map(PracticeEntity::practice)
        .toList();
  }

  @Override
  public int count(Set<UUID> ids) {
    return practices.findAllById(ids).size();
  }
}
