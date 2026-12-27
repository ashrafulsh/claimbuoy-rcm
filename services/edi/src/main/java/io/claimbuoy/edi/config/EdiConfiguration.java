package io.claimbuoy.edi.config;

import io.claimbuoy.edi.application.Acknowledging;
import io.claimbuoy.edi.application.AnswerStore;
import io.claimbuoy.edi.application.Answering;
import io.claimbuoy.edi.application.AuthorizationEvents;
import io.claimbuoy.edi.application.AuthorizationQuestions;
import io.claimbuoy.edi.application.Authorizations;
import io.claimbuoy.edi.application.Exchange;
import io.claimbuoy.edi.application.FileMetrics;
import io.claimbuoy.edi.application.FileStore;
import io.claimbuoy.edi.application.Files;
import io.claimbuoy.edi.application.Inquiries;
import io.claimbuoy.edi.application.InquiryDesk;
import io.claimbuoy.edi.application.InquiryEvents;
import io.claimbuoy.edi.application.InquiryStore;
import io.claimbuoy.edi.application.Intake;
import io.claimbuoy.edi.application.Outbound;
import io.claimbuoy.edi.application.OutboundBatches;
import io.claimbuoy.edi.application.OutboundEvents;
import io.claimbuoy.edi.application.OutboundStore;
import io.claimbuoy.edi.application.PartnerStore;
import io.claimbuoy.edi.application.Partners;
import io.claimbuoy.edi.application.Polls;
import io.claimbuoy.edi.application.Processing;
import io.claimbuoy.edi.application.Questions;
import io.claimbuoy.edi.application.RemitIntake;
import io.claimbuoy.edi.application.RemitStore;
import io.claimbuoy.edi.application.Remittances;
import io.claimbuoy.edi.application.Sending;
import io.claimbuoy.edi.application.StatusEvents;
import io.claimbuoy.edi.application.StatusInquiries;
import io.claimbuoy.edi.application.StatusQuestions;
import io.claimbuoy.edi.application.SubmissionContents;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.crypto.SealedColumn;
import io.claimbuoy.platform.messaging.Outbox;
import io.claimbuoy.platform.reference.PayerReferenceConfiguration;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@EnableScheduling
@Configuration(proxyBeanMethods = false)
@Import(PayerReferenceConfiguration.class)
class EdiConfiguration {

  @Bean
  SealedColumn partnerSecret() {
    return new SealedColumn("partner", "secret_enc");
  }

  @Bean
  SealedColumn remitNames() {
    return new SealedColumn("remit_claim", "names_enc");
  }

  @Bean
  RemitIntake remitIntake(
      RemitStore store,
      FileStore files,
      Outbox outbox,
      FileMetrics metrics,
      TransactionTemplate transaction,
      Clock clock) {
    return new RemitIntake(store, files, outbox, metrics, transaction, clock);
  }

  @Bean
  Remittances remittances(
      RemitStore store,
      RemitIntake intake,
      Audit audit,
      TransactionTemplate transaction,
      Clock clock) {
    return new Remittances(store, intake, audit, transaction, clock);
  }

  @Bean
  TransactionTemplate transaction(PlatformTransactionManager transactions) {
    return new TransactionTemplate(transactions);
  }

  @Bean
  FileMetrics fileMetrics(MeterRegistry metrics, Clock clock) {
    return new FileMetrics(metrics, clock);
  }

  @Bean
  Intake intake(
      FileStore store,
      Outbox outbox,
      FileMetrics metrics,
      TransactionTemplate transaction,
      Clock clock) {
    return new Intake(store, outbox, metrics, transaction, clock);
  }

  @Bean
  Answering answering(PartnerStore partners, FileStore files, Clock clock) {
    return new Answering(partners, files, clock);
  }

  @Bean
  Processing processing(
      FileStore store,
      PartnerStore partners,
      Answering answering,
      Acknowledging acknowledging,
      Authorizations authorizations,
      RemitIntake remittances,
      FileMetrics metrics,
      TransactionTemplate transaction) {
    return new Processing(
        store,
        partners,
        answering,
        acknowledging,
        authorizations,
        remittances,
        metrics,
        transaction);
  }

  @Bean
  Acknowledging acknowledging(AnswerStore store, OutboundEvents events, FileMetrics metrics) {
    return new Acknowledging(store, events, metrics);
  }

  @Bean
  Authorizations authorizations(
      InquiryStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      AuthorizationQuestions questions,
      AuthorizationEvents events,
      TransactionTemplate transaction,
      Clock clock) {
    return new Authorizations(
        store, partners, files, exchange, questions, events, transaction, clock);
  }

  @Bean
  Sending sending(
      FileStore store, Exchange exchange, FileMetrics metrics, TransactionTemplate transaction) {
    return new Sending(store, exchange, metrics, transaction);
  }

  @Bean
  Outbound outbound(
      OutboundStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      SubmissionContents contents,
      OutboundEvents events,
      FileMetrics metrics,
      TransactionTemplate transaction,
      @Value("${claimbuoy.claim-desk.contact}") String contact,
      @Value("${claimbuoy.claim-desk.phone}") String phone,
      Clock clock) {
    return new Outbound(
        store,
        partners,
        files,
        exchange,
        contents,
        events,
        metrics,
        transaction,
        new Outbound.Desk(contact, phone),
        clock);
  }

  @Bean
  OutboundBatches outboundBatches(
      OutboundStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      OutboundEvents events,
      Audit audit,
      TransactionTemplate transaction,
      Clock clock) {
    return new OutboundBatches(store, partners, files, exchange, events, audit, transaction, clock);
  }

  @Bean
  Polls polls(
      PartnerStore partners,
      FileStore files,
      RemitStore remittances,
      Exchange exchange,
      Intake intake,
      Sending sending,
      Outbox outbox,
      FileMetrics metrics,
      TransactionTemplate transaction,
      Clock clock) {
    return new Polls(
        partners,
        files,
        remittances,
        exchange,
        intake,
        sending,
        outbox,
        metrics,
        transaction,
        clock);
  }

  @Bean
  Partners partners(
      PartnerStore store,
      Exchange exchange,
      Audit audit,
      TransactionTemplate transaction,
      Clock clock) {
    return new Partners(store, exchange, audit, transaction, clock);
  }

  @Bean
  InquiryDesk inquiryDesk(
      InquiryStore store,
      PartnerStore partners,
      FileStore files,
      Exchange exchange,
      TransactionTemplate transaction,
      Clock clock) {
    return new InquiryDesk(store, partners, files, exchange, transaction, clock);
  }

  @Bean
  Inquiries inquiries(InquiryDesk desk, Questions questions, InquiryEvents events) {
    return new Inquiries(desk, questions, events);
  }

  @Bean
  StatusInquiries statusInquiries(
      InquiryDesk desk, StatusQuestions questions, StatusEvents events) {
    return new StatusInquiries(desk, questions, events);
  }

  @Bean
  Files files(
      FileStore store,
      PartnerStore partners,
      Intake intake,
      Audit audit,
      TransactionTemplate transaction) {
    return new Files(store, partners, intake, audit, transaction);
  }
}
