package io.claimbuoy.ledger.config;

import io.claimbuoy.ledger.application.ApprovalStore;
import io.claimbuoy.ledger.application.Approvals;
import io.claimbuoy.ledger.application.Charges;
import io.claimbuoy.ledger.application.DepositStore;
import io.claimbuoy.ledger.application.Deposits;
import io.claimbuoy.ledger.application.ExceptionStore;
import io.claimbuoy.ledger.application.Journal;
import io.claimbuoy.ledger.application.JournalReads;
import io.claimbuoy.ledger.application.JournalStore;
import io.claimbuoy.ledger.application.JournalViews;
import io.claimbuoy.ledger.application.LedgerCheckStore;
import io.claimbuoy.ledger.application.LedgerChecks;
import io.claimbuoy.ledger.application.LedgerTaskStore;
import io.claimbuoy.ledger.application.LedgerTasks;
import io.claimbuoy.ledger.application.MoneyEvents;
import io.claimbuoy.ledger.application.PatientAccountStore;
import io.claimbuoy.ledger.application.PeriodStore;
import io.claimbuoy.ledger.application.Periods;
import io.claimbuoy.ledger.application.PostingEvents;
import io.claimbuoy.ledger.application.PostingExceptions;
import io.claimbuoy.ledger.application.PostingReads;
import io.claimbuoy.ledger.application.PostingStore;
import io.claimbuoy.ledger.application.PostingViews;
import io.claimbuoy.ledger.application.Postings;
import io.claimbuoy.ledger.application.PracticeDays;
import io.claimbuoy.ledger.application.ProviderLevelStore;
import io.claimbuoy.ledger.application.ProviderLevels;
import io.claimbuoy.ledger.application.ReversalStore;
import io.claimbuoy.ledger.application.Reversals;
import io.claimbuoy.ledger.application.UnpostStore;
import io.claimbuoy.ledger.application.Unposting;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.reference.PayerReferenceConfiguration;
import io.claimbuoy.platform.web.Permissions;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnableScheduling
@Configuration(proxyBeanMethods = false)
@Import(PayerReferenceConfiguration.class)
class LedgerConfiguration {

  @Bean
  Journal journal(JournalStore store, MoneyEvents events) {
    return new Journal(store, events);
  }

  @Bean
  Charges charges(
      Journal journal, JournalStore store, PracticeDays practices, PatientAccountStore accounts) {
    return new Charges(journal, store, practices, accounts);
  }

  @Bean
  Reversals reversals(
      ReversalStore store,
      PostingStore postings,
      Journal journal,
      PostingEvents events,
      MeterRegistry metrics) {
    return new Reversals(store, postings, journal, events, metrics);
  }

  @Bean
  ProviderLevels providerLevels(ProviderLevelStore store, PostingStore postings, Journal journal) {
    return new ProviderLevels(store, postings, journal);
  }

  @Bean
  Postings postings(
      PostingStore store,
      Journal journal,
      PostingEvents events,
      Reversals reversals,
      ProviderLevels providerLevels) {
    return new Postings(store, journal, events, reversals, providerLevels);
  }

  @Bean
  PostingExceptions postingExceptions(
      ExceptionStore exceptions,
      PostingStore postings,
      Journal journal,
      Reversals reversals,
      Audit audit) {
    return new PostingExceptions(exceptions, postings, journal, reversals, audit);
  }

  @Bean
  Unposting unposting(
      UnpostStore store,
      ReversalStore reversed,
      PostingStore postings,
      ExceptionStore exceptions,
      Reversals reversals,
      ProviderLevels providerLevels,
      Journal journal,
      PostingEvents events) {
    return new Unposting(
        store, reversed, postings, exceptions, reversals, providerLevels, journal, events);
  }

  @Bean
  Approvals approvals(
      ApprovalStore store,
      Unposting unposting,
      PostingExceptions exceptions,
      ExceptionStore problems,
      Permissions permissions,
      Audit audit,
      PlatformTransactionManager transactions) {
    return new Approvals(
        store,
        unposting,
        exceptions,
        problems,
        permissions,
        audit,
        new TransactionTemplate(transactions));
  }

  @Bean
  LedgerTasks ledgerTasks(LedgerTaskStore store, Audit audit) {
    return new LedgerTasks(store, audit);
  }

  @Bean
  PostingViews postingViews(PostingReads reads, PracticeDays practices, Audit audit, Clock clock) {
    return new PostingViews(reads, practices, audit, clock);
  }

  @Bean
  Deposits deposits(
      DepositStore store,
      PostingReads postings,
      PracticeDays practices,
      Journal journal,
      MoneyEvents events,
      Audit audit,
      Clock clock) {
    return new Deposits(store, postings, practices, journal, events, audit, clock);
  }

  @Bean
  JournalViews journalViews(JournalReads reads, Audit audit) {
    return new JournalViews(reads, audit);
  }

  @Bean
  Periods periods(
      PeriodStore store, PracticeDays practices, MoneyEvents events, Audit audit, Clock clock) {
    return new Periods(store, practices, events, audit, clock);
  }

  @Bean
  LedgerChecks ledgerChecks(LedgerCheckStore store) {
    return new LedgerChecks(store);
  }
}
