package io.claimbuoy.platform.audit;

import java.util.Locale;

public enum AuditField {
  NAME,
  CODE,
  NPI,
  TAX_ID(true),
  TIME_ZONE,
  TAXONOMY,
  KIND,
  FILING_INDICATOR,
  ATTACHMENTS,
  RULE,
  EFFECTIVE,
  TERMS,
  PAYER,
  ADJUSTMENT_GROUP,
  ROLE,
  ATTESTED_BY,
  STATUS,
  USERNAME,
  PERSON_NAME(true),
  EMAIL(true),
  PASSWORD(true),
  ROLES,
  ALL_PRACTICES,
  PRACTICES,
  OPERATION,
  REFUSED_WITH,
  REASON,
  LETTER,
  SUBJECT,
  PURPOSE,
  VERSION,
  COUNT,
  FILTERS;

  private final boolean sensitive;

  AuditField() {
    this(false);
  }

  AuditField(boolean sensitive) {
    this.sensitive = sensitive;
  }

  boolean isSensitive() {
    return sensitive;
  }

  String key() {
    return name().toLowerCase(Locale.ROOT);
  }
}
