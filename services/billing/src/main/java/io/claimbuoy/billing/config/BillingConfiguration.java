package io.claimbuoy.billing.config;

import io.claimbuoy.billing.application.Accounts;
import io.claimbuoy.billing.application.AdjustmentRoleStore;
import io.claimbuoy.billing.application.AdjustmentRoles;
import io.claimbuoy.billing.application.AnswerCache;
import io.claimbuoy.billing.application.AuthorizationDesk;
import io.claimbuoy.billing.application.AuthorizationMetrics;
import io.claimbuoy.billing.application.CheckAnnouncer;
import io.claimbuoy.billing.application.CheckedTiers;
import io.claimbuoy.billing.application.ClaimAnswerStore;
import io.claimbuoy.billing.application.ClaimAnswers;
import io.claimbuoy.billing.application.ClaimEvents;
import io.claimbuoy.billing.application.ClaimFlow;
import io.claimbuoy.billing.application.ClaimPaymentStore;
import io.claimbuoy.billing.application.ClaimPayments;
import io.claimbuoy.billing.application.ClaimStatuses;
import io.claimbuoy.billing.application.ClaimStore;
import io.claimbuoy.billing.application.Claims;
import io.claimbuoy.billing.application.CodeCache;
import io.claimbuoy.billing.application.CodeSetStore;
import io.claimbuoy.billing.application.CodeSets;
import io.claimbuoy.billing.application.Codes;
import io.claimbuoy.billing.application.ContractStore;
import io.claimbuoy.billing.application.Contracts;
import io.claimbuoy.billing.application.CoverageRules;
import io.claimbuoy.billing.application.EligibilityChecks;
import io.claimbuoy.billing.application.EligibilityStore;
import io.claimbuoy.billing.application.EncounterEvents;
import io.claimbuoy.billing.application.EncounterImports;
import io.claimbuoy.billing.application.EncounterNotes;
import io.claimbuoy.billing.application.EncounterStore;
import io.claimbuoy.billing.application.Encounters;
import io.claimbuoy.billing.application.FeeScheduleStore;
import io.claimbuoy.billing.application.FeeSchedules;
import io.claimbuoy.billing.application.FileLoad;
import io.claimbuoy.billing.application.GrantsCache;
import io.claimbuoy.billing.application.JournalDesk;
import io.claimbuoy.billing.application.PatientCoverages;
import io.claimbuoy.billing.application.PatientEvents;
import io.claimbuoy.billing.application.PatientStore;
import io.claimbuoy.billing.application.Patients;
import io.claimbuoy.billing.application.PayerDesk;
import io.claimbuoy.billing.application.PayerStore;
import io.claimbuoy.billing.application.Payers;
import io.claimbuoy.billing.application.People;
import io.claimbuoy.billing.application.PersonStore;
import io.claimbuoy.billing.application.PlannedVisitStore;
import io.claimbuoy.billing.application.PlannedVisits;
import io.claimbuoy.billing.application.PracticeAddressStore;
import io.claimbuoy.billing.application.PracticeAddresses;
import io.claimbuoy.billing.application.PracticeStore;
import io.claimbuoy.billing.application.Practices;
import io.claimbuoy.billing.application.PriceCache;
import io.claimbuoy.billing.application.Prices;
import io.claimbuoy.billing.application.PriorAuthStore;
import io.claimbuoy.billing.application.PriorAuths;
import io.claimbuoy.billing.application.ProviderStore;
import io.claimbuoy.billing.application.Providers;
import io.claimbuoy.billing.application.ReferenceEvents;
import io.claimbuoy.billing.application.RuleSetStore;
import io.claimbuoy.billing.application.RuleSets;
import io.claimbuoy.billing.application.RuleTester;
import io.claimbuoy.billing.application.RulesCache;
import io.claimbuoy.billing.application.ScrubStore;
import io.claimbuoy.billing.application.Scrubs;
import io.claimbuoy.billing.application.SignIns;
import io.claimbuoy.billing.application.SilenceStore;
import io.claimbuoy.billing.application.SilenceWatch;
import io.claimbuoy.billing.application.StatusDesk;
import io.claimbuoy.billing.application.StatusInquiryStore;
import io.claimbuoy.billing.application.Submissions;
import io.claimbuoy.billing.application.SystemCheckStore;
import io.claimbuoy.billing.application.SystemChecks;
import io.claimbuoy.billing.application.TaxIdStore;
import io.claimbuoy.billing.application.TaxIds;
import io.claimbuoy.billing.application.TenantStore;
import io.claimbuoy.billing.application.Tenants;
import io.claimbuoy.billing.application.TransitKeyReads;
import io.claimbuoy.billing.application.Voids;
import io.claimbuoy.billing.application.Workplaces;
import io.claimbuoy.billing.domain.scrub.ScrubRule;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.crypto.SealedColumn;
import io.claimbuoy.platform.crypto.TransitDesk;
import io.claimbuoy.platform.tenancy.TenantSwitch;
import io.claimbuoy.platform.tenancy.TenantWalk;
import io.claimbuoy.platform.web.GrantsSource;
import io.claimbuoy.platform.web.Permissions;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.io.InputStream;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.random.RandomGenerator;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.task.VirtualThreadTaskExecutor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class BillingConfiguration {

  @Bean
  Practices practices(
      PracticeStore store, TenantStore tenants, ReferenceEvents events, Audit audit) {
    return new Practices(store, tenants, events, audit);
  }

  @Bean
  SealedColumn practiceTaxId() {
    return new SealedColumn("practice", "tax_id_enc");
  }

  @Bean
  TaxIds taxIds(TaxIdStore store, PracticeStore practices, Audit audit) {
    return new TaxIds(store, practices, audit);
  }

  @Bean
  Providers providers(
      ProviderStore store, PracticeStore practices, TenantStore tenants, Audit audit) {
    return new Providers(store, practices, tenants, audit);
  }

  @Bean
  Payers payers(PayerStore store, ReferenceEvents events, Audit audit) {
    return new Payers(store, events, audit);
  }

  @Bean
  AdjustmentRoles adjustmentRoles(
      AdjustmentRoleStore store, PayerStore payers, ReferenceEvents events, Audit audit) {
    return new AdjustmentRoles(store, payers, events, audit);
  }

  @Bean
  CodeSets codeSets(
      CodeSetStore store,
      Audit audit,
      Clock clock,
      MeterRegistry metrics,
      PlatformTransactionManager transactions) {
    return new CodeSets(
        store,
        audit,
        clock,
        loads("cb.code.load", metrics, transactions),
        new TransactionTemplate(transactions));
  }

  private static FileLoad loads(
      String timer, MeterRegistry metrics, PlatformTransactionManager transactions) {
    return new FileLoad(metrics.timer(timer), new TransactionTemplate(transactions));
  }

  @Bean
  FeeSchedules feeSchedules(
      FeeScheduleStore store,
      PayerStore payers,
      PracticeStore practices,
      Audit audit,
      MeterRegistry metrics,
      PlatformTransactionManager transactions) {
    return new FeeSchedules(
        store,
        payers,
        practices,
        audit,
        loads("cb.fee.load", metrics, transactions),
        new TransactionTemplate(transactions));
  }

  @Bean
  Contracts contracts(
      ContractStore store,
      FeeScheduleStore schedules,
      PracticeStore practices,
      PayerStore payers,
      Audit audit) {
    return new Contracts(store, schedules, practices, payers, audit);
  }

  @Bean
  CoverageRules coverageRules(PayerStore payers, Clock clock) {
    return new CoverageRules(payers, clock);
  }

  @Bean
  Patients patients(
      PatientStore store,
      PracticeStore practices,
      CoverageRules rules,
      PatientEvents events,
      Audit audit,
      MeterRegistry metrics) {
    return new Patients(
        store,
        practices,
        rules,
        events,
        audit,
        metrics.counter("cb.patient.duplicate.warned")::increment);
  }

  @Bean
  PatientCoverages patientCoverages(
      PatientStore store,
      ClaimStore claims,
      PayerStore payers,
      CoverageRules rules,
      PatientEvents events,
      Audit audit,
      Clock clock) {
    return new PatientCoverages(store, claims, payers, rules, events, audit, clock);
  }

  @Bean
  EligibilityChecks eligibilityChecks(
      EligibilityStore store,
      PatientStore patients,
      PayerStore payers,
      PracticeStore practices,
      PatientCoverages coverages,
      PayerDesk desk,
      AnswerCache cache,
      Audit audit,
      Clock clock,
      MeterRegistry metrics,
      PlatformTransactionManager transactions) {
    return new EligibilityChecks(
        store,
        patients,
        payers,
        practices,
        coverages,
        desk,
        cache,
        audit,
        clock,
        state -> metrics.counter("cb.eligibility.settled", "state", state.name()).increment(),
        new TransactionTemplate(transactions));
  }

  @Bean
  PlannedVisits plannedVisits(
      PlannedVisitStore store,
      EligibilityStore checks,
      PatientStore patients,
      PracticeStore practices,
      PayerDesk desk,
      Audit audit,
      Clock clock,
      @Value("${claimbuoy.night-questions-of-a-payer:500}") int mostOfOnePayer) {
    return new PlannedVisits(
        store, checks, patients, practices, desk, audit, clock, mostOfOnePayer);
  }

  @Bean
  AuthorizationMetrics authorizationMetrics(MeterRegistry metrics) {
    return new AuthorizationMetrics(metrics);
  }

  @Bean
  Encounters encounters(
      EncounterStore store,
      PatientStore patients,
      PracticeStore practices,
      ProviderStore providers,
      FeeScheduleStore schedules,
      Codes codes,
      EncounterEvents events,
      Scrubs scrubs,
      ClaimFlow claims,
      MeterRegistry metrics,
      Audit audit,
      Clock clock) {
    return new Encounters(
        store, patients, practices, providers, schedules, codes, events, scrubs, claims, metrics,
        audit, clock);
  }

  @Bean
  Voids voids(Encounters encounters, JournalDesk journal) {
    return new Voids(encounters, journal);
  }

  @Bean
  Scrubs scrubs(
      ScrubStore store,
      RuleSets rules,
      ClaimFlow claims,
      MeterRegistry metrics,
      Audit audit,
      Clock clock) {
    return new Scrubs(store, rules, claims, metrics, audit, clock);
  }

  @Bean
  ClaimFlow claimFlow(
      ClaimStore store, PayerStore payers, Prices prices, ClaimEvents events, Clock clock) {
    return new ClaimFlow(store, payers, prices, events, clock);
  }

  @Bean
  Claims claims(ClaimStore store, Scrubs scrubs, MeterRegistry metrics, Audit audit, Clock clock) {
    return new Claims(store, scrubs, metrics, audit, clock);
  }

  @Bean
  PracticeAddresses practiceAddresses(
      PracticeAddressStore store, PracticeStore practices, Audit audit) {
    return new PracticeAddresses(store, practices, audit);
  }

  @Bean
  SecureRandom claimNumbers() {
    return new SecureRandom();
  }

  @Bean
  Submissions submissions(
      ClaimStore store,
      PracticeStore practices,
      PracticeAddresses addresses,
      PayerStore payers,
      ClaimEvents events,
      RandomGenerator claimNumbers,
      MeterRegistry metrics,
      Audit audit,
      Clock clock) {
    return new Submissions(
        store, practices, addresses, payers, events, claimNumbers, metrics, audit, clock);
  }

  @Bean
  ClaimAnswers claimAnswers(
      ClaimAnswerStore store,
      CodeSetStore codes,
      ClaimEvents events,
      MeterRegistry metrics,
      Clock clock) {
    return new ClaimAnswers(store, codes, events, metrics, clock);
  }

  @Bean
  ClaimPayments claimPayments(
      ClaimPaymentStore store, ClaimStore claims, ClaimEvents events, Clock clock) {
    return new ClaimPayments(store, claims, events, clock);
  }

  @Bean
  ClaimStatuses claimStatuses(
      StatusInquiryStore store,
      ClaimStore claims,
      CodeSetStore codes,
      StatusDesk desk,
      Audit audit,
      Clock clock,
      PlatformTransactionManager transactions) {
    return new ClaimStatuses(
        store, claims, codes, desk, audit, clock, new TransactionTemplate(transactions));
  }

  @Bean
  SilenceWatch silenceWatch(
      SilenceStore store, StatusDesk desk, MeterRegistry metrics, Clock clock) {
    return new SilenceWatch(store, desk, metrics, clock);
  }

  @Bean
  RuleSets ruleSets(
      RuleSetStore store,
      ScrubStore visits,
      RulesCache cache,
      RuleTester tester,
      Audit audit,
      Clock clock,
      JsonMapper json,
      PlatformTransactionManager transactions)
      throws IOException {
    try (InputStream file = new ClassPathResource("scrub/base-rules.json").getInputStream()) {
      return new RuleSets(
          store,
          visits,
          cache,
          tester,
          json.readValue(file, new TypeReference<List<ScrubRule.Wanted>>() {}),
          audit,
          clock,
          new TransactionTemplate(transactions));
    }
  }

  @Bean
  EncounterImports encounterImports(
      EncounterStore store, FeeScheduleStore schedules, Audit audit, Clock clock) {
    return new EncounterImports(store, schedules, audit, clock);
  }

  @Bean
  EncounterNotes encounterNotes(
      EncounterStore store,
      PatientStore patients,
      ProviderStore providers,
      PayerStore payers,
      PriorAuthStore authorizations,
      CodeSetStore codes,
      FeeScheduleStore schedules,
      Audit audit,
      Clock clock) {
    return new EncounterNotes(
        store, patients, providers, payers, authorizations, codes, schedules, audit, clock);
  }

  @Bean
  PriorAuths priorAuths(
      PriorAuthStore store,
      PatientStore patients,
      PayerStore payers,
      PracticeStore practices,
      ProviderStore providers,
      Codes codes,
      AuthorizationDesk desk,
      AuthorizationMetrics metrics,
      Audit audit,
      Clock clock,
      PlatformTransactionManager transactions) {
    return new PriorAuths(
        store,
        patients,
        payers,
        practices,
        providers,
        codes,
        desk,
        metrics,
        audit,
        clock,
        new TransactionTemplate(transactions));
  }

  @Bean
  Prices prices(
      ContractStore contracts,
      FeeScheduleStore schedules,
      PriceCache cache,
      MeterRegistry metrics,
      PlatformTransactionManager transactions) {
    TransactionTemplate reads = new TransactionTemplate(transactions);
    reads.setReadOnly(true);
    return new Prices(
        contracts,
        schedules,
        cache,
        reason -> metrics.counter("cb.price.missing", "reason", reason.name()).increment(),
        reads);
  }

  @Bean
  Codes codes(
      CodeSetStore store, CodeCache cache, Clock clock, PlatformTransactionManager transactions) {
    TransactionTemplate reads = new TransactionTemplate(transactions);
    reads.setReadOnly(true);
    return new Codes(store, cache, clock, reads);
  }

  @Bean
  Workplaces workplaces(TenantStore tenants, PracticeStore practices) {
    return new Workplaces(tenants, practices);
  }

  @Bean
  People people(
      PersonStore store,
      PracticeStore practices,
      Accounts accounts,
      GrantsCache grants,
      Permissions permissions,
      Audit audit,
      PlatformTransactionManager transactions) {
    return new People(
        store,
        practices,
        accounts,
        grants,
        permissions,
        audit,
        new TransactionTemplate(transactions));
  }

  @Bean
  Tenants tenants(
      TenantStore store, People people, TenantSwitch tenants, ReferenceEvents events, Audit audit) {
    return new Tenants(store, people, tenants, events, audit);
  }

  @Bean
  SignIns signIns(GrantsSource grants, Audit audit) {
    return new SignIns(grants, audit);
  }

  @Bean
  TransitKeyReads transitKeyReads(TransitDesk desk, Audit audit) {
    return new TransitKeyReads(desk, audit);
  }

  @Bean
  TenantWalk tenantWalk(TenantWalk.ActiveTenants tenants, MeterRegistry metrics) {
    return new TenantWalk(tenants, metrics);
  }

  @Bean
  CheckedTiers checkedTiers(@Value("${claimbuoy.search}") boolean search) {
    return CheckedTiers.withSearch(search);
  }

  @Bean
  SystemChecks systemChecks(
      SystemCheckStore store,
      CheckAnnouncer announcer,
      CheckedTiers tiers,
      Clock clock,
      Audit audit,
      PlatformTransactionManager transactions) {
    return new SystemChecks(
        store,
        announcer,
        tiers,
        clock,
        new VirtualThreadTaskExecutor("system-check-"),
        audit,
        new TransactionTemplate(transactions));
  }
}
