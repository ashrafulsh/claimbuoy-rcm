package io.claimbuoy.billing.adapter.out.jpa;

import io.claimbuoy.billing.domain.Person;
import io.claimbuoy.platform.tenancy.TenantScope;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;
import org.hibernate.annotations.UuidGenerator;

@Entity
@Table(name = "app_user")
class PersonEntity {

  @Id
  @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
  private UUID id;

  @Column(updatable = false)
  private UUID tenantId;

  @Column(updatable = false)
  private UUID createdBy;

  @Column(updatable = false)
  private UUID subject;

  @Column(updatable = false)
  private String username;

  private String displayName;
  private String email;
  private boolean allPractices;

  @Enumerated(EnumType.STRING)
  private Person.Status status = Person.Status.ACTIVE;

  @Version private int version;

  protected PersonEntity() {}

  PersonEntity(
      TenantScope creator, UUID subject, String username, String displayName, String email) {
    this.tenantId = creator.tenant();
    this.createdBy = creator.actor();
    this.subject = subject;
    this.username = username;
    this.displayName = displayName;
    this.email = email;
  }

  UUID id() {
    return id;
  }

  void seeAllPractices(boolean all) {
    this.allPractices = all;
  }

  void deactivate() {
    this.status = Person.Status.DEACTIVATED;
  }
}
