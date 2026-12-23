package io.claimbuoy.fixture.adapter.out.jpa;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
public class StoredClaim {

  @Id private Long id;

  public Long id() {
    return id;
  }
}
