package io.claimbuoy.billing.adapter.out.jpa;

import io.claimbuoy.billing.domain.Practice;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

interface PracticeRepository extends JpaRepository<PracticeEntity, UUID> {

  List<PracticeEntity> findByCodeGreaterThanOrderByCode(String code, Limit most);

  List<PracticeEntity> findByStatusOrderByCode(Practice.Status status);
}
