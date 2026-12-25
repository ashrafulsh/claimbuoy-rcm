package io.claimbuoy.edi.application;

import io.claimbuoy.edi.application.Exchange.PartnerAway;
import io.claimbuoy.edi.application.Exchange.PartnerRefused;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.Partner.Details;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.transaction.support.TransactionTemplate;

public class Partners {

  public record Tested(boolean reached, long millis, String trouble) {}

  private static final Pattern EXCHANGE_ID = Pattern.compile("[A-Z0-9]{2,15}");
  private static final Pattern SECRET = Pattern.compile("[!-~]{16,200}");
  private static final int MOST_PAYERS = 200;
  private static final Duration WHILE_A_PERSON_WAITS = Duration.ofSeconds(7);

  private final PartnerStore store;
  private final Exchange exchange;
  private final Audit audit;
  private final TransactionTemplate transaction;
  private final Clock clock;

  public Partners(
      PartnerStore store,
      Exchange exchange,
      Audit audit,
      TransactionTemplate transaction,
      Clock clock) {
    this.store = store;
    this.exchange = exchange;
    this.audit = audit;
    this.transaction = transaction;
    this.clock = clock;
  }

  @Audited(AuditAction.PARTNER_ADDED)
  public Partner add(Details wanted, String secret) {
    return transaction.execute(
        status -> {
          check(wanted, true, secret);
          Partner added = store.add(wanted, secret);
          audit
              .note(AuditSubject.PARTNER, added.id(), null)
              .with(AuditField.NAME, wanted.name())
              .with(AuditField.PAYER, wanted.payerIds())
              .with(AuditField.SENDER, wanted.senderId())
              .with(AuditField.RECEIVER, wanted.receiverId())
              .with(AuditField.URL, wanted.address())
              .with(AuditField.PACE, wanted.pollSeconds())
              .with(AuditField.STATUS, wanted.status());
          return added;
        });
  }

  @Audited(AuditAction.PARTNER_CHANGED)
  public Partner change(UUID id, String ifMatch, Details wanted, String newSecret) {
    return transaction.execute(
        status -> {
          Partner known = store.find(id).orElseThrow(Problems::notFound);
          EntityTags.require(ifMatch, known.version());
          check(wanted, false, newSecret);
          Details before = known.details();
          var note =
              audit
                  .note(AuditSubject.PARTNER, id, null)
                  .changed(AuditField.NAME, before.name(), wanted.name())
                  .changed(AuditField.PAYER, before.payerIds(), wanted.payerIds())
                  .changed(AuditField.SENDER, before.senderId(), wanted.senderId())
                  .changed(AuditField.RECEIVER, before.receiverId(), wanted.receiverId())
                  .changed(AuditField.URL, before.address(), wanted.address())
                  .changed(AuditField.PACE, before.pollSeconds(), wanted.pollSeconds())
                  .changed(AuditField.STATUS, before.status(), wanted.status());
          if (newSecret != null) {
            note.with(AuditField.SECRET, true);
          }
          return store.save(
              new Partner(id, wanted, known.lastContactAt(), null, known.version()), newSecret);
        });
  }

  public Partner get(UUID id) {
    return transaction.execute(status -> store.find(id)).orElseThrow(Problems::notFound);
  }

  public Page<Partner> page(String cursor, Integer limit) {
    int size = Page.size(limit);
    UUID last = Page.afterId(cursor);
    return Page.of(
        transaction.execute(status -> store.after(last, size + 1)),
        size,
        partner -> partner.id().toString());
  }

  public Tested test(UUID id) {
    Partner partner = get(id);
    String secret = transaction.execute(status -> store.secret(id)).orElseThrow();
    Instant begun = clock.instant();
    try {
      exchange.reach(Exchange.line(partner, secret), WHILE_A_PERSON_WAITS);
      return new Tested(true, Duration.between(begun, clock.instant()).toMillis(), null);
    } catch (PartnerAway | PartnerRefused trouble) {
      return new Tested(
          false, Duration.between(begun, clock.instant()).toMillis(), trouble.getMessage());
    }
  }

  private void check(Details wanted, boolean secretNeeded, String secret) {
    new Faults()
        .text(wanted.name(), "#/name", 1, 60)
        .unless(
            wanted.payerIds().size() <= MOST_PAYERS
                && new HashSet<>(wanted.payerIds()).size() == wanted.payerIds().size()
                && (wanted.payerIds().isEmpty() || store.payersExist(wanted.payerIds())),
            "#/payerIds",
            "Choose payers from the list, each once.")
        .matches(
            wanted.senderId(),
            EXCHANGE_ID,
            "#/senderId",
            "Write 2 to 15 capital letters or digits.")
        .matches(
            wanted.receiverId(),
            EXCHANGE_ID,
            "#/receiverId",
            "Write 2 to 15 capital letters or digits.")
        .unless(
            wanted.address() != null && exchange.mayBeCalled(wanted.address()),
            "#/address",
            "This address is not on the list of allowed partners.")
        .unless(
            wanted.pollSeconds() >= 30 && wanted.pollSeconds() <= 3600,
            "#/pollSeconds",
            "Write 30 to 3600 seconds.")
        .unless(wanted.status() != null, "#/status", "Choose a state.")
        .unless(
            secret == null ? !secretNeeded : SECRET.matcher(secret).matches(),
            "#/secret",
            "Write 16 to 200 signs without a space.")
        .raise();
  }
}
