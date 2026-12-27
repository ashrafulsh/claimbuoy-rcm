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
  PARTNER,
  SENDER,
  RECEIVER,
  URL,
  PACE,
  SECRET(true),
  ADJUSTMENT_GROUP,
  ROLE,
  ATTESTED_BY,
  STATUS,
  USERNAME,
  PERSON_NAME(true),
  EMAIL(true),
  BIRTH_DATE(true),
  SEX,
  ADDRESS(true),
  PHONE(true),
  GUARANTOR(true),
  MEMBER_ID(true),
  SUBSCRIBER(true),
  NUMBER,
  PATIENT,
  ORDER,
  RELATIONSHIP,
  COVERAGE,
  SERVICE_TYPE,
  SERVICE_DATE,
  CHARGE,
  PROVIDER,
  PLACE,
  DIAGNOSES,
  MODIFIERS,
  UNITS,
  PRICE_CHANGED,
  ESTIMATE,
  ESTIMATE_DATE,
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
  AMOUNTS,
  AMOUNTS_OF_FILE,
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
