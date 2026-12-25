package io.claimbuoy.billing.application;

import static io.claimbuoy.platform.web.Permissions.PLATFORM_ADMIN;
import static io.claimbuoy.platform.web.Permissions.TENANT_ADMIN;

import io.claimbuoy.billing.application.Accounts.NewAccount;
import io.claimbuoy.billing.domain.Person;
import io.claimbuoy.platform.audit.Audit;
import io.claimbuoy.platform.audit.AuditAction;
import io.claimbuoy.platform.audit.AuditField;
import io.claimbuoy.platform.audit.AuditSubject;
import io.claimbuoy.platform.audit.Audited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Permissions;
import io.claimbuoy.platform.web.Problems;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

public class People {

  public record NewPerson(
      String username,
      String name,
      String email,
      String password,
      List<String> roles,
      boolean allPractices,
      List<UUID> practices) {

    @Override
    public String toString() {
      return "NewPerson[username=" + username + "]";
    }
  }

  private static final Logger LOG = LoggerFactory.getLogger(People.class);
  private static final Pattern USERNAME = Pattern.compile("[a-z][a-z0-9._-]{2,39}");
  private static final Pattern EMAIL = Pattern.compile("[^\\s@]{1,64}@[^\\s@]{1,189}");
  private static final int MOST_PRACTICES = 1000;
  private static final int MOST_IN_LINE = 3;
  private static final Duration PATIENCE = Duration.ofSeconds(2);

  private final PersonStore store;
  private final PracticeStore practices;
  private final Accounts accounts;
  private final GrantsCache grants;
  private final Permissions permissions;
  private final Audit audit;
  private final TransactionTemplate transaction;
  private final Semaphore places = new Semaphore(MOST_IN_LINE);
  private final Semaphore turn = new Semaphore(1, true);

  public People(
      PersonStore store,
      PracticeStore practices,
      Accounts accounts,
      GrantsCache grants,
      Permissions permissions,
      Audit audit,
      TransactionTemplate transaction) {
    this.store = store;
    this.practices = practices;
    this.accounts = accounts;
    this.grants = grants;
    this.permissions = permissions;
    this.audit = audit;
    this.transaction = transaction;
  }

  @Audited(AuditAction.PERSON_ADDED)
  public Person add(NewPerson wanted) {
    Faults faults =
        new Faults()
            .matches(
                wanted.username(),
                USERNAME,
                "#/username",
                "Write 3 to 40 small letters, digits, dots or dashes, a letter first.")
            .text(wanted.name(), "#/name", 1, 80)
            .matches(wanted.email(), EMAIL, "#/email", "Write an e-mail address.")
            .unless(
                wanted.password() != null
                    && wanted.password().length() >= 12
                    && wanted.password().length() <= 128,
                "#/password",
                "Write 12 to 128 characters.");
    checkRoles(faults, wanted.roles());
    checkPractices(faults, wanted.practices());
    faults.raise();
    Set<String> roles = Set.copyOf(wanted.roles());
    refuseClash(roles);
    return oneAtATime(
        () -> {
          store.lockAdministrators();
          TenantScope scope = TenantContext.require();
          Set<UUID> seen = Set.copyOf(wanted.practices());
          requireKnown(seen);
          UUID subject =
              accounts.open(
                  new NewAccount(
                      scope.tenant(),
                      wanted.username(),
                      wanted.name(),
                      wanted.email(),
                      wanted.password(),
                      roles),
                  store::knows);
          afterwards(TransactionSynchronization.STATUS_ROLLED_BACK, () -> accounts.remove(subject));
          UUID id = store.add(subject, wanted.username(), wanted.name(), wanted.email());
          store.setRoles(id, roles);
          store.setPractices(id, wanted.allPractices(), seen);
          audit
              .note(AuditSubject.PERSON, id, null)
              .with(AuditField.USERNAME, wanted.username())
              .with(AuditField.PERSON_NAME, wanted.name())
              .with(AuditField.EMAIL, wanted.email())
              .with(AuditField.ROLES, roles)
              .with(AuditField.ALL_PRACTICES, wanted.allPractices())
              .with(AuditField.PRACTICES, seen);
          LOG.atInfo()
              .addKeyValue("roles", roles)
              .addKeyValue("actor", scope.actor())
              .log("the person {} was added", id);
          return get(id);
        });
  }

  @Audited(AuditAction.PERSON_ROLES_CHANGED)
  public Person changeRoles(UUID id, String ifMatch, List<String> wanted) {
    Faults faults = new Faults();
    checkRoles(faults, wanted);
    faults.raise();
    Set<String> roles = Set.copyOf(wanted);
    oneAtATime(
        () -> {
          Person person = getOpen(id);
          if (person.roles().equals(roles)) {
            audit.unchanged();
            return person;
          }
          EntityTags.require(ifMatch, person.version());
          refuseClash(roles);
          if (!roles.contains(TENANT_ADMIN)) {
            keepAnAdministrator(person);
          }
          store.setRoles(id, roles);
          audit
              .note(AuditSubject.PERSON, id, null)
              .changed(AuditField.ROLES, person.roles(), roles);
          LOG.atInfo()
              .addKeyValue("roles_before", person.roles())
              .addKeyValue("roles", roles)
              .addKeyValue("actor", TenantContext.require().actor())
              .log("the roles of the person {} changed", id);
          forgetGrants(person);
          return person;
        });
    return bringToKeycloak(id);
  }

  @Audited(AuditAction.PERSON_PRACTICES_CHANGED)
  public Person changePractices(UUID id, String ifMatch, boolean all, List<UUID> wanted) {
    Faults faults = new Faults();
    checkPractices(faults, wanted);
    faults.raise();
    Set<UUID> seen = Set.copyOf(wanted);
    return oneAtATime(
        () -> {
          Person person = getOpen(id);
          EntityTags.require(ifMatch, person.version());
          requireKnown(seen);
          store.setPractices(id, all, seen);
          audit
              .note(AuditSubject.PERSON, id, null)
              .changed(AuditField.ALL_PRACTICES, person.allPractices(), all)
              .changed(AuditField.PRACTICES, person.practices(), seen);
          LOG.atInfo()
              .addKeyValue("practices", all ? "all" : seen)
              .addKeyValue("actor", TenantContext.require().actor())
              .log("the practices of the person {} changed", id);
          forgetGrants(person);
          return get(id);
        });
  }

  @Audited(AuditAction.PERSON_DEACTIVATED)
  public Person deactivate(UUID id) {
    oneAtATime(
        () -> {
          store.lockAdministrators();
          Person person = get(id);
          if (person.status() == Person.Status.ACTIVE) {
            keepAnAdministrator(person);
            store.deactivate(id);
            audit
                .note(AuditSubject.PERSON, id, null)
                .changed(AuditField.STATUS, person.status(), Person.Status.DEACTIVATED);
            LOG.atInfo()
                .addKeyValue("actor", TenantContext.require().actor())
                .log("the person {} was deactivated", id);
            forgetGrants(person);
          } else {
            audit.unchanged();
          }
          return person;
        });
    return bringToKeycloak(id);
  }

  public Person find(UUID id) {
    return withEveryPractice(() -> get(id));
  }

  public Page<Person> page(String cursor, Integer limit) {
    int size = Page.size(limit);
    String after = Page.after(cursor);
    return Page.of(withEveryPractice(() -> store.after(after, size + 1)), size, Person::username);
  }

  private <T> T withEveryPractice(Supplier<T> reading) {
    return TenantContext.<T, RuntimeException>call(
        TenantContext.require().withEveryPractice(),
        () -> transaction.execute(status -> reading.get()));
  }

  private Person oneAtATime(Supplier<Person> change) {
    if (!places.tryAcquire()) {
      throw busy();
    }
    try {
      if (!isMyTurn()) {
        throw busy();
      }
      try {
        return transaction.execute(status -> change.get());
      } finally {
        turn.release();
      }
    } finally {
      places.release();
    }
  }

  private static RuntimeException busy() {
    return Problems.refusal(
        HttpStatus.SERVICE_UNAVAILABLE,
        "accounts-busy",
        "Other accounts are being changed right now. Try again in a moment.");
  }

  private boolean isMyTurn() {
    try {
      return turn.tryAcquire(PATIENCE.toMillis(), TimeUnit.MILLISECONDS);
    } catch (InterruptedException stopped) {
      Thread.currentThread().interrupt();
      return false;
    }
  }

  private Person bringToKeycloak(UUID id) {
    return oneAtATime(
        () -> {
          store.lockAdministrators();
          Person person = get(id);
          if (person.status() == Person.Status.ACTIVE) {
            accounts.changeRoles(person.subject(), person.roles());
          } else {
            accounts.close(person.subject());
          }
          return person;
        });
  }

  private Person getOpen(UUID id) {
    store.lockAdministrators();
    Person person = get(id);
    if (person.status() == Person.Status.DEACTIVATED) {
      throw Problems.refusal(HttpStatus.CONFLICT, "person-deactivated", "This account is closed.");
    }
    return person;
  }

  private Person get(UUID id) {
    return store.find(id).orElseThrow(Problems::notFound);
  }

  private void keepAnAdministrator(Person person) {
    if (person.roles().contains(TENANT_ADMIN) && !store.hasOtherAdministrator(person.id())) {
      throw Problems.refusal(
          HttpStatus.UNPROCESSABLE_CONTENT,
          "last-administrator",
          "This is the only active tenant administrator. Name another one first.");
    }
  }

  private void requireKnown(Set<UUID> wanted) {
    new Faults()
        .unless(
            wanted.isEmpty() || practices.count(wanted) == wanted.size(),
            "#/practiceIds",
            "One of these practices does not exist.")
        .raise();
  }

  private void checkRoles(Faults faults, List<String> roles) {
    faults.list(roles, "#/roles", 1, permissions.roles().size());
    faults.unless(
        roles == null || !roles.contains(PLATFORM_ADMIN),
        "#/roles",
        "PLATFORM_ADMIN is not a role of a tenant.");
  }

  private static void checkPractices(Faults faults, List<UUID> wanted) {
    faults.list(wanted, "#/practiceIds", 0, MOST_PRACTICES);
  }

  private void refuseClash(Set<String> roles) {
    permissions
        .clash(roles)
        .ifPresent(
            pair -> {
              throw Problems.faults(
                  "toxic-role-pair",
                  "One person may not hold " + pair.getFirst() + " and " + pair.getLast() + ".",
                  List.of(
                      new Problems.Fault(
                          "#/roles",
                          pair.getFirst() + " and " + pair.getLast() + " do not go together.")));
            });
  }

  private void forgetGrants(Person person) {
    UUID tenant = TenantContext.require().tenant();
    afterwards(
        TransactionSynchronization.STATUS_COMMITTED, () -> grants.forget(tenant, person.subject()));
  }

  private static void afterwards(int wanted, Runnable work) {
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCompletion(int status) {
            if (status == wanted) {
              work.run();
            }
          }
        });
  }
}
