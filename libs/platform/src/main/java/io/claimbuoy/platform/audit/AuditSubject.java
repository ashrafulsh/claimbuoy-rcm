package io.claimbuoy.platform.audit;

public enum AuditSubject {
  TENANT("tenants"),
  PRACTICE("practices"),
  PROVIDER("providers"),
  PAYER("payers"),
  CODE_SET("code-sets"),
  ADJUSTMENT_ROLE("adjustment-roles"),
  CONTRACT("contracts"),
  FEE_SCHEDULE("fee-schedules"),
  PATIENT("patients"),
  COVERAGE("coverages"),
  ELIGIBILITY_CHECK("eligibility-checks"),
  PRIOR_AUTH("prior-auths"),
  PLANNED_VISIT("planned-visits"),
  ENCOUNTER("encounters"),
  SCRUB_RUN("scrub-runs"),
  SCRUB_FINDING("scrub-findings"),
  CLAIM("claims"),
  CLAIM_BATCH("claim-batches"),
  RULE_SET("rule-sets"),
  JOURNAL_ENTRY("entries"),
  POSTING_EXCEPTION("posting-exceptions"),
  CLAIM_POSTING("claim-postings"),
  POSTING("postings"),
  APPROVAL("approval-requests"),
  PROVIDER_ADJUSTMENT("provider-adjustments"),
  LEDGER_TASK("tasks"),
  DEPOSIT("deposits"),
  PERIOD("periods"),
  PARTNER("partners"),
  FILE("files"),
  REMITTANCE("remittances"),
  PERSON("users"),
  SYSTEM_CHECK("system-checks"),
  DEAD_LETTER("dead-letters"),
  SESSION("session-events"),
  DATA_KEY("keys"),
  REQUEST(null);

  private final String path;

  AuditSubject(String path) {
    this.path = path;
  }

  public static AuditSubject at(String address) {
    for (AuditSubject subject : values()) {
      if (subject.path != null && address.matches(".*/" + subject.path + "(/.*)?")) {
        return subject;
      }
    }
    return REQUEST;
  }
}
