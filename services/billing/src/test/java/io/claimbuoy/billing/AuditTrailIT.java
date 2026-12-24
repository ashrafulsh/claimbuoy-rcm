package io.claimbuoy.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.billing.Office.Worker;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.SignedTokens;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class AuditTrailIT {

  private static final String ROOT = "/api/billing/v1/";

  private record Entry(
      UUID actor,
      String action,
      UUID entity,
      UUID practice,
      String outcome,
      JsonNode detail,
      String kind,
      String address) {}

  private static final String ADDRESS = "203.0.113.9";

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;

  private Office office;
  private Worker admin;
  private Api api;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
    admin = office.with("TENANT_ADMIN");
    api = new Api(port, admin.token());
  }

  @Test
  void aChangedPracticeShowsTheOldAndTheNewName() {
    UUID practice = office.practice("QFP");

    Answer changed =
        api.send(
            "PUT",
            ROOT + "practices/" + practice,
            Map.of(
                "name",
                "Quill Family Practice",
                "npi",
                "9000000015",
                "timeZone",
                "America/Chicago",
                "status",
                "ACTIVE"),
            "If-Match",
            "\"0\"");

    assertThat(changed.status()).isEqualTo(200);
    Entry entry = onlyEntry();
    assertThat(entry.action()).isEqualTo("PRACTICE_CHANGED");
    assertThat(entry.outcome()).isEqualTo("OK");
    assertThat(entry.actor()).isEqualTo(admin.id());
    assertThat(entry.entity()).isEqualTo(practice).isEqualTo(entry.practice());
    assertThat(entry.detail())
        .isEqualTo(
            JsonMapper.shared()
                .readTree(
                    """
                    {"acting_roles": ["TENANT_ADMIN"],
                     "name": {"old": "Practice QFP", "new": "Quill Family Practice"}}
                    """));
  }

  @Test
  void aRefusedChangeOfAPracticeLeavesNoEntry() {
    UUID practice = office.practice("QFP");

    assertThat(
            api.send(
                    "PUT",
                    ROOT + "practices/" + practice,
                    Map.of(
                        "name",
                        "Other",
                        "npi",
                        "9000000015",
                        "timeZone",
                        "UTC",
                        "status",
                        "ACTIVE"),
                    "If-Match",
                    "\"9\"")
                .status())
        .isEqualTo(412);

    assertThat(entries(office.tenant)).isEmpty();
  }

  @Test
  void aForeignPracticeIsRecordedAsDenied() {
    UUID foreign = new Office(database, transactions).practice("LFP");
    Worker manager = office.with("BILLING_MANAGER");

    assertThat(api.as(manager.token()).get(ROOT + "practices/" + foreign).status()).isEqualTo(404);

    Entry entry = onlyEntry();
    assertThat(entry.action()).isEqualTo("ACCESS_DENIED");
    assertThat(entry.outcome()).isEqualTo("DENIED");
    assertThat(entry.actor()).isEqualTo(manager.id());
    assertThat(entry.entity()).isEqualTo(foreign);
    assertThat(entry.detail().path("refused_with").asString()).isEqualTo("not-found");
  }

  @Test
  void aCallWithoutThePermissionIsRecordedAsDenied() {
    Worker biller = office.with("BILLER");

    assertThat(api.as(biller.token()).get(ROOT + "users").status()).isEqualTo(403);

    assertThat(onlyEntry().detail().path("refused_with").asString()).isEqualTo("access-denied");
  }

  @Test
  void aStrangerWithATokenOfTheTenantIsRecordedThere() {
    UUID stranger = UUID.randomUUID();
    String token = SignedTokens.LOCAL.person(office.tenant, stranger, "BILLER");

    assertThat(api.as(token).send("GET", ROOT + "me", "", "X-CB-Client", ADDRESS).status())
        .isEqualTo(403);

    Entry entry = onlyEntry();
    assertThat(entry.actor()).isNull();
    assertThat(entry.kind()).isEqualTo("USER");
    assertThat(entry.address()).isEqualTo(ADDRESS);
    assertThat(entry.detail().path("subject").asString()).isEqualTo(stranger.toString());
  }

  @Test
  void aTokenForPeopleAtAnInternalAddressIsRecordedInTheChainOfTheSystem() {
    UUID stranger = UUID.randomUUID();
    String token = SignedTokens.LOCAL.person(office.tenant, stranger, "BILLER");

    assertThat(
            api.as(token)
                .send("GET", "/internal/v1/keys/transit/1", "", "X-CB-Client", ADDRESS)
                .status())
        .isEqualTo(403);

    assertThat(deniedTo(stranger.toString()))
        .extracting(Entry::kind, Entry::address)
        .containsExactly(tuple("USER", ADDRESS));
  }

  @Test
  void aServiceThatIsNotACallerIsRecordedByItsName() {
    String client = "probe-" + UUID.randomUUID();

    assertThat(
            api.as(SignedTokens.LOCAL.service(client))
                .send(
                    "GET",
                    "/internal/v1/keys/transit/1",
                    "",
                    "X-CB-Tenant",
                    office.tenant.toString(),
                    "X-CB-Client",
                    ADDRESS)
                .status())
        .isEqualTo(403);

    assertThat(deniedTo("claimbuoy-" + client))
        .extracting(Entry::kind, Entry::address)
        .containsExactly(tuple("SERVICE", null));
  }

  private List<Entry> deniedTo(String subject) {
    return entries(TenantScope.SYSTEM).stream()
        .filter(entry -> entry.action().equals("ACCESS_DENIED"))
        .filter(entry -> entry.detail().path("subject").asString("").equals(subject))
        .toList();
  }

  @Test
  void aNewPersonIsRecordedWithoutNameAndAddress() {
    Map<String, Object> wanted = person("BILLER");
    Object username = wanted.get("username");

    Answer added = api.post(ROOT + "users", wanted);

    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    Entry entry = onlyEntry();
    assertThat(entry.action()).isEqualTo("PERSON_ADDED");
    assertThat(entry.detail().path("hidden").toString()).isEqualTo("[\"email\",\"person_name\"]");
    assertThat(entry.detail().path("username").asString()).isEqualTo(username);
    assertThat(entry.detail().toString())
        .doesNotContain("Quimby", "secret.example", "first-password");
  }

  @Test
  void rolesAndPracticesOfAPersonAreRecordedOldAndNew() {
    UUID practice = office.practice("QFP");
    Answer added = api.post(ROOT + "users", person("CODER"));
    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    String person = ROOT + "users/" + added.body().path("id").asString();

    Answer roles =
        api.send(
            "PUT", person + "/roles", Map.of("roles", List.of("BILLER")), "If-Match", added.tag());
    assertThat(roles.status()).as("%s", roles.body()).isEqualTo(200);
    Answer same =
        api.send(
            "PUT", person + "/roles", Map.of("roles", List.of("BILLER")), "If-Match", roles.tag());
    assertThat(same.status()).as("%s", same.body()).isEqualTo(200);
    Answer practices =
        api.send(
            "PUT",
            person + "/practices",
            Map.of("allPractices", false, "practiceIds", List.of(practice)),
            "If-Match",
            same.tag());
    assertThat(practices.status()).as("%s", practices.body()).isEqualTo(200);

    List<Entry> entries = entries(office.tenant);
    assertThat(entries)
        .extracting(Entry::action)
        .containsExactly("PERSON_ADDED", "PERSON_ROLES_CHANGED", "PERSON_PRACTICES_CHANGED");
    assertThat(entries.get(1).detail().path("roles").toString())
        .contains("\"old\":[\"CODER\"]", "\"new\":[\"BILLER\"]");
    assertThat(entries.getLast().detail().path("practices").toString())
        .contains("\"new\":[\"" + practice + "\"]");
    assertThat(entries.getLast().detail().path("all_practices").toString())
        .contains("\"old\":true", "\"new\":false");
  }

  @Test
  void aNewTenantBeginsItsOwnChain() {
    String username = "gil." + UUID.randomUUID().toString().substring(0, 8);
    Answer added =
        api.as(SignedTokens.LOCAL.platformAdmin())
            .post(
                ROOT + "tenants",
                Map.of(
                    "name",
                    "Tenant " + username,
                    "administrator",
                    Map.of(
                        "username",
                        username,
                        "name",
                        "Gil Farrow",
                        "email",
                        username + "@claimbuoy.example",
                        "password",
                        "first-password-1")));

    assertThat(added.status()).as("%s", added.body()).isEqualTo(201);
    assertThat(entries(added.id()))
        .extracting(Entry::action)
        .containsExactly("TENANT_ADDED", "PERSON_ADDED");
  }

  @Test
  void aSignInAndASignOutNameThePersonAndTheAddress() {
    Worker biller = office.with("BILLER");

    assertThat(tell(office.tenant, biller.subject(), "SIGNED_IN").status()).isEqualTo(204);
    assertThat(tell(office.tenant, biller.subject(), "SIGNED_OUT").status()).isEqualTo(204);

    List<Entry> entries = entries(office.tenant);
    assertThat(entries).extracting(Entry::action).containsExactly("SIGNED_IN", "SIGNED_OUT");
    assertThat(entries)
        .allSatisfy(
            entry -> {
              assertThat(entry.actor()).isEqualTo(biller.id());
              assertThat(entry.kind()).isEqualTo("USER");
              assertThat(entry.address()).isEqualTo(ADDRESS);
              assertThat(entry.detail().path("client").asString()).isEqualTo("claimbuoy-gate");
            });
  }

  @Test
  void aSignInOfSomebodyUnknownIsRecordedWithTheSubject() {
    UUID stranger = UUID.randomUUID();

    assertThat(tell(office.tenant, stranger, "SIGNED_IN").status()).isEqualTo(204);

    Entry entry = onlyEntry();
    assertThat(entry.actor()).isNull();
    assertThat(entry.kind()).isEqualTo("SERVICE");
    assertThat(entry.detail().path("subject").asString()).isEqualTo(stranger.toString());
  }

  @Test
  void aSignInOfAPlatformAdministratorIsInTheChainOfTheSystem() {
    UUID administrator = UUID.randomUUID();

    assertThat(tell(TenantScope.SYSTEM, administrator, "SIGNED_IN").status()).isEqualTo(204);

    assertThat(entries(TenantScope.SYSTEM))
        .filteredOn(entry -> administrator.equals(entry.actor()))
        .extracting(Entry::action)
        .containsExactly("SIGNED_IN");
  }

  @Test
  void aSessionEventOfAnotherServiceIsRefused() {
    Answer refused =
        api.as(SignedTokens.LOCAL.service("edi"))
            .send(
                "POST",
                "/internal/v1/session-events",
                Map.of("subject", admin.subject(), "kind", "SIGNED_IN"),
                "X-CB-Tenant",
                office.tenant.toString());

    assertThat(refused.status()).isEqualTo(403);
    assertThat(entries(office.tenant)).isEmpty();
  }

  private Answer tell(UUID tenant, UUID subject, String kind) {
    return api.as(SignedTokens.LOCAL.service("gate"))
        .send(
            "POST",
            "/internal/v1/session-events",
            Map.of("subject", subject, "kind", kind),
            "X-CB-Tenant",
            tenant.toString(),
            "X-CB-Client",
            ADDRESS);
  }

  private static Map<String, Object> person(String role) {
    String username = "ada." + UUID.randomUUID().toString().substring(0, 8);
    return Map.of(
        "username",
        username,
        "name",
        "Adaline Quimby",
        "email",
        username + "@secret.example",
        "password",
        "first-password-1",
        "roles",
        List.of(role),
        "allPractices",
        true,
        "practiceIds",
        List.of());
  }

  private Entry onlyEntry() {
    List<Entry> entries = entries(office.tenant);
    assertThat(entries).hasSize(1);
    return entries.getFirst();
  }

  private List<Entry> entries(UUID tenant) {
    return TenantContext.<List<Entry>, RuntimeException>call(
        new TenantScope(tenant, null, true, Set.of()),
        () ->
            new TransactionTemplate(transactions)
                .execute(
                    status ->
                        database
                            .sql(
                                """
                                select actor_id, action, entity_id, practice_id, outcome,
                                       detail::text, actor_kind, host(source_ip)
                                  from audit_log where tenant_id = ? order by seq
                                """)
                            .param(tenant)
                            .query(
                                (row, _) ->
                                    new Entry(
                                        row.getObject(1, UUID.class),
                                        row.getString(2),
                                        row.getObject(3, UUID.class),
                                        row.getObject(4, UUID.class),
                                        row.getString(5),
                                        JsonMapper.shared().readTree(row.getString(6)),
                                        row.getString(7),
                                        row.getString(8)))
                            .list()));
  }
}
