package io.claimbuoy.billing.adapter.out.jdbc;

import io.claimbuoy.billing.application.PayerStore;
import io.claimbuoy.billing.domain.Days;
import io.claimbuoy.billing.domain.Payer;
import io.claimbuoy.billing.domain.PayerRule;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
class JdbcPayerStore implements PayerStore {

  private static final String COLUMNS =
      """
      id, electronic_id, name, kind, claim_filing_indicator, supports_attachments, status, version
      """;
  private static final String RULE_COLUMNS =
      """
      id, lower(effective) as first_day, upper(effective) - 1 as last_day, filing_unit,
      filing_value, secondary_filing_basis, corrected_claim_policy, corrected_filing_days,
      prior_auth_route, auth_required_masks, auth_urgent_hours, auth_standard_days,
      appeal_levels::text, notice_presumed_days, overpayment_days,
      omits_pr_in_reversal, file_answer_hours, claim_answer_days, decision_days
      """;

  private final JdbcClient database;
  private final JsonMapper json;

  JdbcPayerStore(JdbcClient database, JsonMapper json) {
    this.database = database;
    this.json = json;
  }

  @Override
  public Payer add(
      String electronicId,
      String name,
      Payer.Kind kind,
      String claimFilingIndicator,
      boolean supportsAttachments) {
    try {
      return database
          .sql(
              """
              insert into payer
                (tenant_id, electronic_id, name, kind, claim_filing_indicator,
                 supports_attachments, created_by)
              values (:tenant, :electronicId, :name, :kind, :indicator, :attachments, :actor)
              returning\s"""
                  + COLUMNS)
          .param("tenant", TenantContext.require().tenant())
          .param("electronicId", electronicId)
          .param("name", name)
          .param("kind", kind.name())
          .param("indicator", claimFilingIndicator)
          .param("attachments", supportsAttachments)
          .param("actor", TenantContext.require().actor())
          .query(Payer.class)
          .single();
    } catch (DuplicateKeyException taken) {
      throw Problems.faults(
          "electronic-id-taken",
          "Another payer has this electronic id.",
          List.of(new Problems.Fault("#/electronicId", "Another payer has this electronic id.")));
    }
  }

  @Override
  public Optional<Payer> find(UUID id) {
    return database
        .sql("select " + COLUMNS + " from payer where id = :id")
        .param("id", id)
        .query(Payer.class)
        .optional();
  }

  @Override
  public Map<UUID, String> names(Set<UUID> ids) {
    return database
        .sql("select id, name from payer where id = any (:ids)")
        .param("ids", ids.toArray(UUID[]::new))
        .query((row, number) -> Map.entry(row.getObject("id", UUID.class), row.getString("name")))
        .list()
        .stream()
        .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
  }

  @Override
  public Payer save(Payer changed) {
    return database
        .sql(
            """
            update payer
               set name = :name, kind = :kind, claim_filing_indicator = :indicator,
                   supports_attachments = :attachments, status = :status, version = version + 1
             where id = :id and version = :version
            returning\s"""
                + COLUMNS)
        .param("name", changed.name())
        .param("kind", changed.kind().name())
        .param("indicator", changed.claimFilingIndicator())
        .param("attachments", changed.supportsAttachments())
        .param("status", changed.status().name())
        .param("id", changed.id())
        .param("version", changed.version())
        .query(Payer.class)
        .optional()
        .orElseThrow(() -> new OptimisticLockingFailureException("the payer was changed"));
  }

  @Override
  public List<Payer> after(String electronicId, String text, int most) {
    String start = text == null ? "%" : Like.literal(text) + "%";
    return database
        .sql(
            "select "
                + COLUMNS
                + """
                   from payer
                  where electronic_id > :after
                    and (lower(name) like :middle or lower(electronic_id) like :start)
                  order by electronic_id limit :most
                """)
        .param("after", electronicId)
        .param("middle", "%" + start)
        .param("start", start)
        .param("most", most)
        .query(Payer.class)
        .list();
  }

  @Override
  public List<PayerRule> rules(UUID payer) {
    return database
        .sql(
            "select "
                + RULE_COLUMNS
                + " from payer_rule where payer_id = :payer order by effective desc limit 1000")
        .param("payer", payer)
        .query(this::rule)
        .list();
  }

  @Override
  public PayerRule addRule(UUID payer, Days effective, PayerRule.Terms terms) {
    return written(
        """
        insert into payer_rule
          (tenant_id, created_by, payer_id, effective, filing_unit, filing_value,
           secondary_filing_basis, corrected_claim_policy, corrected_filing_days,
           prior_auth_route, auth_required_masks, auth_urgent_hours, auth_standard_days,
           appeal_levels, notice_presumed_days, overpayment_days, omits_pr_in_reversal,
           file_answer_hours, claim_answer_days, decision_days)
        values (:tenant, :actor, :payer, daterange(:first, :last, '[]'), :filingUnit,
                :filingValue, :basis, :policy, :correctedDays, :route, :masks, :urgentHours,
                :standardDays, :levels::jsonb, :presumed, :overpayment, :omits,
                :fileHours, :claimDays, :decisionDays)
        returning\s""",
        payer,
        null,
        effective,
        terms);
  }

  @Override
  public PayerRule saveRule(UUID payer, PayerRule changed) {
    return written(
        """
        update payer_rule
           set effective = daterange(:first, :last, '[]'), filing_unit = :filingUnit,
               filing_value = :filingValue, secondary_filing_basis = :basis,
               corrected_claim_policy = :policy, corrected_filing_days = :correctedDays,
               prior_auth_route = :route, auth_required_masks = :masks,
               auth_urgent_hours = :urgentHours, auth_standard_days = :standardDays, appeal_levels = :levels::jsonb,
               notice_presumed_days = :presumed, overpayment_days = :overpayment,
               omits_pr_in_reversal = :omits, file_answer_hours = :fileHours,
               claim_answer_days = :claimDays, decision_days = :decisionDays
         where id = :id and payer_id = :payer
        returning\s""",
        payer,
        changed.id(),
        changed.effective(),
        changed.terms());
  }

  private PayerRule written(
      String statement, UUID payer, UUID id, Days effective, PayerRule.Terms terms) {
    PayerRule.Authorizations authorizations = terms.authorizations();
    try {
      return database
          .sql(statement + RULE_COLUMNS)
          .param("tenant", TenantContext.require().tenant())
          .param("actor", TenantContext.require().actor())
          .param("payer", payer)
          .param("id", id)
          .param("first", effective.first())
          .param("last", effective.last())
          .param("filingUnit", terms.filingUnit().name())
          .param("filingValue", terms.filingValue())
          .param("basis", terms.secondaryFilingBasis().name())
          .param("policy", terms.correctedClaimPolicy().name())
          .param("correctedDays", terms.correctedFilingDays())
          .param("route", authorizations.route().name())
          .param("masks", authorizations.requiredFor().toArray(String[]::new))
          .param("urgentHours", authorizations.urgentHours())
          .param("standardDays", authorizations.standardDays())
          .param("levels", json.writeValueAsString(terms.appealLevels()))
          .param("presumed", terms.noticePresumedDays())
          .param("overpayment", terms.overpaymentDays())
          .param("omits", terms.omitsPatientShareInReversal())
          .param("fileHours", terms.patience().fileAnswerHours())
          .param("claimDays", terms.patience().claimAnswerDays())
          .param("decisionDays", terms.patience().decisionDays())
          .query(this::rule)
          .single();
    } catch (DataIntegrityViolationException refused) {
      if (Problems.violates(refused, "payer_rule_one_at_a_time")) {
        String detail = "Another rule of this payer is valid on some of these days.";
        throw Problems.faults(
            "rule-overlaps", detail, List.of(new Problems.Fault("#/firstDay", detail)));
      }
      throw refused;
    }
  }

  private PayerRule rule(ResultSet row, int number) throws SQLException {
    return new PayerRule(
        row.getObject("id", UUID.class),
        new Days(
            row.getObject("first_day", LocalDate.class),
            row.getObject("last_day", LocalDate.class)),
        new PayerRule.Terms(
            PayerRule.FilingUnit.valueOf(row.getString("filing_unit")),
            row.getInt("filing_value"),
            PayerRule.SecondaryFilingBasis.valueOf(row.getString("secondary_filing_basis")),
            PayerRule.CorrectedClaimPolicy.valueOf(row.getString("corrected_claim_policy")),
            row.getInt("corrected_filing_days"),
            new PayerRule.Authorizations(
                PayerRule.PriorAuthRoute.valueOf(row.getString("prior_auth_route")),
                List.of((String[]) row.getArray("auth_required_masks").getArray()),
                row.getObject("auth_urgent_hours", Integer.class),
                row.getObject("auth_standard_days", Integer.class)),
            List.of(json.readValue(row.getString("appeal_levels"), PayerRule.AppealLevel[].class)),
            row.getInt("notice_presumed_days"),
            row.getObject("overpayment_days", Integer.class),
            row.getBoolean("omits_pr_in_reversal"),
            new PayerRule.Patience(
                row.getInt("file_answer_hours"),
                row.getInt("claim_answer_days"),
                row.getInt("decision_days"))));
  }
}
