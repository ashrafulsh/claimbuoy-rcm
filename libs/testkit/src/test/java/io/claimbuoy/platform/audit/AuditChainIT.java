package io.claimbuoy.platform.audit;

import static java.util.stream.Collectors.toSet;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.EventContract;
import io.claimbuoy.testkit.RoundTrips;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.ErrorResponseException;

class AuditChainIT extends AuditTest {

  @Autowired private RoundTrips trips;

  @Test
  void parallelWritesHaveNoGap() {
    try (ExecutorService threads = Executors.newFixedThreadPool(16)) {
      IntStream.range(0, 200).forEach(number -> threads.submit(() -> rename(1)));
    }

    assertThat(numbers())
        .containsExactlyElementsOf(LongStream.rangeClosed(1, 200).boxed().toList());
    assertThat(checked(List.of())).isEqualTo(new AuditVerifier.Chain(200, null));
  }

  @Test
  void anEntrySaysWhoDidWhatToWhich() {
    rename(1);

    assertThat(entries())
        .singleElement()
        .satisfies(
            entry ->
                assertThat(entry)
                    .containsEntry("tenant_id", tenant)
                    .containsEntry("actor_id", PERSON)
                    .containsEntry("actor_kind", "USER")
                    .containsEntry("action", "PRACTICE_CHANGED")
                    .containsEntry("entity_type", "PRACTICE")
                    .containsEntry("entity_id", PRACTICE)
                    .containsEntry("practice_id", PRACTICE)
                    .containsEntry("outcome", "OK")
                    .containsEntry(
                        "said",
                        "{\"name\": {\"new\": \"Quill Family Practice\", \"old\": \"Quill\"}}"));
  }

  @Test
  void everyEntryIsAlsoAnEvent() {
    rename(2);

    List<Map<String, Object>> sent =
        reading(
            () ->
                database
                    .sql(
                        """
                        select msg_key, payload::text as body,
                               payload -> 'payload' ->> 'seq' as seq,
                               payload -> 'payload' ->> 'hash' as hash
                          from outbox where destination = 'cb.audit.entry.v1' and tenant_id = ?
                         order by seq
                        """)
                    .param(tenant)
                    .query()
                    .listOfRows());

    assertThat(sent)
        .hasSize(2)
        .allSatisfy(
            event -> {
              assertThat(event).containsEntry("msg_key", tenant + ":ledger");
              assertThat(EventContract.faults("cb.audit.entry.v1", (String) event.get("body")))
                  .isEmpty();
            });
    assertThat(sent.stream().map(event -> event.get("seq"))).containsExactly("1", "2");
    assertThat(sent.stream().map(event -> event.get("hash")).collect(toSet())).hasSize(2);
  }

  @Test
  void manyEntriesCostTheRoundTripsOfOne() {
    rename(1);

    int one = trips.during(() -> rename(1));
    int many = trips.during(() -> rename(50));

    assertThat(many).as("%s", trips.seen()).isEqualTo(one).isEqualTo(2);
  }

  @Test
  void namesThatOnlyLookTheSameStayApart() {
    asClerk(() -> deeds.rename(PRACTICE, "Caf\u00e9", "Cafe\u0301", 1));

    assertThat(entries().getFirst().get("said").toString()).contains("Caf\u00e9", "Cafe\u0301");
    assertThat(checked(List.of())).isEqualTo(new AuditVerifier.Chain(1, null));
  }

  @Test
  void aFailedWriteLeavesNoEntry() {
    assertThatThrownBy(() -> asClerk(() -> deeds.renameAndFail(PRACTICE)))
        .hasMessage("failed on purpose");

    assertThat(entries()).isEmpty();
  }

  @Test
  void aStepThatIsTakenBackLeavesNoEntry() {
    TransactionTemplate apart = new TransactionTemplate(transaction.getTransactionManager());
    apart.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);

    asClerk(() -> deeds.renameAfterATry(PRACTICE, apart));

    assertThat(entries()).hasSize(2);
    assertThat(entries().toString()).contains("first", "kept").doesNotContain("undone");
  }

  @Test
  void aFailedEntryTakesTheWriteBack() {
    rename(1);
    asOwner("alter table audit_log add constraint shut check (seq < 2) not valid");
    try {
      assertThatThrownBy(
              () ->
                  asClerk(
                      () ->
                          transaction.executeWithoutResult(
                              status -> {
                                database
                                    .sql(
                                        """
                                        insert into probe_step (id, tenant_id, state)
                                        values (?, ?, 'NEW')
                                        """)
                                    .params(tenant, tenant)
                                    .update();
                                deeds.rename(PRACTICE, "a", "b", 1);
                              })))
          .hasMessageContaining("shut");
    } finally {
      asOwner("alter table audit_log drop constraint shut");
    }

    assertThat(numbers()).containsExactly(1L);
    assertThat(
            reading(
                () ->
                    database
                        .sql("select count(*) from probe_step where tenant_id = ?")
                        .param(tenant)
                        .query(Long.class)
                        .single()))
        .isZero();
  }

  @Test
  void aReadIsWrittenBeforeItsAnswer() {
    asClerk(() -> assertThat(deeds.look(PRACTICE)).isEqualTo("seen"));

    assertThat(numbers()).containsExactly(1L);
  }

  @Test
  void aReadWithoutItsEntryHasNoAnswer() {
    rename(1);
    asOwner("alter table audit_log add constraint shut check (seq < 2) not valid");
    try {
      assertThatThrownBy(() -> asClerk(() -> deeds.look(PRACTICE)))
          .isInstanceOfSatisfying(
              ErrorResponseException.class,
              refused -> assertThat(refused.getStatusCode().value()).isEqualTo(503));
    } finally {
      asOwner("alter table audit_log drop constraint shut");
    }
  }

  @Test
  void anAuditedMethodMayNotForgetItsEntry() {
    assertThatThrownBy(() -> asClerk(deeds::forget)).isInstanceOf(IllegalStateException.class);
    asClerk(deeds::changeNothing);

    assertThat(entries()).isEmpty();
  }

  @Test
  void anEntryNeedsAnAction() {
    assertThatThrownBy(() -> asClerk(deeds::noteWithoutAnAction))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void theSystemHasAChainToo() {
    TenantContext.run(TenantScope.system(null), () -> deeds.rename(PRACTICE, "a", "b", 1));

    assertThat(
            TenantContext.<AuditVerifier.Chain, RuntimeException>call(
                    TenantScope.wholeTenant(TenantScope.SYSTEM),
                    () -> transaction.execute(status -> verifier.check(List.of())))
                .broken())
        .isNull();
  }

  @Test
  void practicesOfOthersStayUnseen() {
    rename(1);

    TenantScope elsewhere = new TenantScope(tenant, PERSON, false, Set.of(UUID.randomUUID()));
    Long seen =
        TenantContext.<Long, RuntimeException>call(
            elsewhere,
            () ->
                transaction.execute(
                    status ->
                        database.sql("select count(*) from audit_log").query(Long.class).single()));

    assertThat(seen).isZero();
  }
}
