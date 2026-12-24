package io.claimbuoy.billing.adapter.out.jpa;

import io.claimbuoy.billing.domain.Practice;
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
@Table(name = "practice")
class PracticeEntity {

  @Id
  @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
  private UUID id;

  @Column(updatable = false)
  private UUID tenantId;

  @Column(updatable = false)
  private UUID createdBy;

  @Column(updatable = false)
  private String code;

  private String name;
  private String npi;
  private String timeZone;

  @Enumerated(EnumType.STRING)
  private Practice.Status status = Practice.Status.ACTIVE;

  @Version private int version;

  protected PracticeEntity() {}

  PracticeEntity(TenantScope creator, String code) {
    this.tenantId = creator.tenant();
    this.createdBy = creator.actor();
    this.code = code;
  }

  PracticeEntity describe(String newName, String newNpi, String newTimeZone) {
    this.name = newName;
    this.npi = newNpi;
    this.timeZone = newTimeZone;
    return this;
  }

  PracticeEntity turn(Practice.Status newStatus) {
    this.status = newStatus;
    return this;
  }

  Practice practice() {
    return new Practice(id, code, name, npi, timeZone, status, version);
  }
}
