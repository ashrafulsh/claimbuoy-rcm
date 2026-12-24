package io.claimbuoy.platform.audit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AuditRightsIT extends AuditTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "update audit_log set outcome = 'OK'",
        "delete from audit_log",
        "truncate audit_log",
        "delete from audit_chain_head",
        "update audit_chain_head set tenant_id = tenant_id",
        "update data_key set wrapped_key = ''",
        "delete from data_key"
      })
  void theServiceItselfCannotRewriteItsHistory(String statement) {
    rename(1);

    assertThatThrownBy(() -> reading(() -> database.sql(statement).update()))
        .rootCause()
        .hasMessageContaining("permission denied");
  }
}
