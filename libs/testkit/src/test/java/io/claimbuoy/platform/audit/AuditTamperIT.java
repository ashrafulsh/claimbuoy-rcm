package io.claimbuoy.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AuditTamperIT extends AuditTest {

  private static final AuditVerifier.Chain WHOLE = new AuditVerifier.Chain(6, null);

  private AuditVerifier.Anchor anchor;

  @BeforeEach
  void sixEntriesAndAnAnchorAtTheFifth() {
    rename(6);
    Map<String, Object> fifth = entries().get(4);
    anchor = new AuditVerifier.Anchor("ledger", tenant, 5, hex(fifth.get("hash")));
    assertThat(checked(List.of(anchor))).isEqualTo(WHOLE);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "actor_id = null",
        "actor_kind = 'SYSTEM'",
        "action = 'PRACTICE_ADDED'",
        "entity_type = 'PERSON'",
        "entity_id = null",
        "practice_id = null",
        "outcome = 'DENIED'",
        "source_ip = '10.0.0.1'",
        "source_ip = '10.0.0.1/8'",
        "detail = '{}'",
        "detail = '[]'",
        "detail = '{\"n\": 1e5000}'",
        "trace_id = 'x'",
        "at = at + interval '1 microsecond'",
        "id = gen_random_uuid()",
        "prev_hash = hash",
        "hash = prev_hash"
      })
  void aChangedColumnIsFound(String change) {
    asOwner("update audit_log set " + change + " where seq = 3");

    assertThat(checked(List.of())).isEqualTo(new AuditVerifier.Chain(2, 3L));
  }

  @Test
  void aMissingRowIsFound() {
    asOwner("delete from audit_log where seq = 4");

    assertThat(checked(List.of()).broken()).isEqualTo(4);
  }

  @Test
  void swappedRowsAreFound() {
    asOwner(
        "update audit_log set seq = 100 where seq = 2",
        "update audit_log set seq = 2 where seq = 3",
        "update audit_log set seq = 3 where seq = 100");

    assertThat(checked(List.of()).broken()).isEqualTo(2);
  }

  @Test
  void aCutTailIsFoundByTheHead() {
    asOwner("delete from audit_log where seq > 4");

    assertThat(checked(List.of()).broken()).isEqualTo(5);
  }

  @Test
  void aCutTailWithAChangedHeadIsFoundByTheAnchorOnly() {
    asOwner(
        "alter table audit_chain_head disable trigger user",
        "delete from audit_log where seq > 4",
        """
        update audit_chain_head h set seq = 4, hash = l.hash
          from audit_log l where l.tenant_id = h.tenant_id and l.seq = 4
        """,
        "alter table audit_chain_head enable trigger user");

    assertThat(checked(List.of())).isEqualTo(new AuditVerifier.Chain(4, null));
    assertThat(checked(List.of(anchor)).broken()).isEqualTo(5);
  }

  @Test
  void aChainThatWasWrittenAnewIsFoundByTheAnchor() {
    AuditVerifier.Anchor other =
        new AuditVerifier.Anchor("ledger", tenant, 5, HexFormat.of().formatHex(HashChain.start()));

    assertThat(checked(List.of(other)).broken()).isEqualTo(5);
  }

  @Test
  void aChainWithoutItsHeadIsFound() {
    asOwner("delete from audit_chain_head");

    assertThat(checked(List.of()).broken()).isEqualTo(1);
  }

  @Test
  void anAddedRowBehindTheHeadIsFound() {
    asOwner(
        """
        insert into audit_log
        select tenant_id, 7, gen_random_uuid(), at, actor_id, actor_kind, action, entity_type,
               entity_id, practice_id, outcome, source_ip, detail, trace_id, hash, hash
          from audit_log where seq = 6
        """);

    assertThat(checked(List.of()).broken()).isEqualTo(7);
  }

  @Test
  void theHeadNeverGoesBack() {
    assertThatThrownBy(() -> asOwner("update audit_chain_head set seq = 5"))
        .hasMessageContaining("audit chain");
  }

  private static String hex(Object bytes) {
    return HexFormat.of().formatHex((byte[]) bytes);
  }
}
