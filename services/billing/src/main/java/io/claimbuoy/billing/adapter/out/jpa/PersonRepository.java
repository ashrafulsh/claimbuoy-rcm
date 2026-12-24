package io.claimbuoy.billing.adapter.out.jpa;

import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface PersonRepository extends JpaRepository<PersonEntity, UUID> {

  boolean existsBySubject(UUID subject);
}
