package io.claimbuoy.edi.application;

import java.time.Clock;
import org.springframework.transaction.support.TransactionTemplate;

public record InquiryDesk(
    InquiryStore store,
    PartnerStore partners,
    FileStore files,
    Exchange exchange,
    TransactionTemplate transaction,
    Clock clock) {}
