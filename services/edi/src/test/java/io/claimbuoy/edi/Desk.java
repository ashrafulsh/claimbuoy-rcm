package io.claimbuoy.edi;

import static java.nio.charset.StandardCharsets.US_ASCII;

import io.claimbuoy.edi.StubPartner.Mailbox;
import io.claimbuoy.edi.application.FileStore;
import io.claimbuoy.edi.application.Partners;
import io.claimbuoy.edi.application.Polls;
import io.claimbuoy.edi.application.Processing;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.platform.reference.TenantRefs;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@TestComponent
class Desk {

  record Office(UUID tenant, UUID partner, Mailbox mailbox) {}

  private final JdbcClient database;
  private final TransactionTemplate transaction;
  private final TenantRefs tenants;
  private final Partners partners;
  private final Polls polls;
  private final Processing processing;
  private final FileStore files;

  Desk(
      JdbcClient database,
      PlatformTransactionManager transactions,
      TenantRefs tenants,
      Partners partners,
      Polls polls,
      Processing processing,
      FileStore files) {
    this.database = database;
    this.transaction = new TransactionTemplate(transactions);
    this.tenants = tenants;
    this.partners = partners;
    this.polls = polls;
    this.processing = processing;
    this.files = files;
  }

  Office open() {
    return open(UUID.randomUUID());
  }

  Office open(UUID tenant) {
    inside(
        tenant,
        () ->
            transaction.execute(
                status -> {
                  tenants.ensureTenant(tenant);
                  return tenant;
                }));
    String mailbox = "m" + UUID.randomUUID();
    Partner partner =
        inside(tenant, () -> partners.add(details(mailbox, address(mailbox)), StubPartner.SECRET));
    return new Office(tenant, partner.id(), StubPartner.LOCAL.mailbox(mailbox));
  }

  Office openFor(UUID payer) {
    Office office = open();
    read(
        office,
        () ->
            database
                .sql(
                    """
                    insert into payer_ref (payer_id, tenant_id, electronic_id, name, kind, version)
                    values (?, ?, 'ZZPAY01', 'Zorblatt', 'COMMERCIAL', 1)
                    """)
                .params(payer, office.tenant())
                .update());
    read(
        office,
        () ->
            database.sql("update partner set payer_ids = array[?]::uuid[]").param(payer).update());
    return office;
  }

  static String address(String mailbox) {
    return StubPartner.LOCAL.origin() + "/mailbox/" + mailbox;
  }

  static Partner.Details details(String name, String address) {
    return new Partner.Details(
        name, List.of(), "CLAIMBUOY", "PAYERSIM", address, 3600, Partner.Status.ACTIVE);
  }

  void poll(Office office) {
    inside(
        office.tenant(),
        () -> {
          polls.poll(office.partner());
          return null;
        });
  }

  UUID received(Office office, byte[] content) {
    UUID id = UUID.randomUUID();
    byte[] hash = HexFormat.of().parseHex(StubPartner.sha256(content));
    return read(
        office,
        () -> {
          files.chunk(id, 0, content);
          return files
              .arrive(
                  new FileStore.Arrived(id, office.partner(), null, "a.txt", hash, content.length))
              .orElseThrow();
        });
  }

  void process(Office office, UUID file) {
    inside(
        office.tenant(),
        () -> {
          processing.process(file);
          return null;
        });
  }

  static <T> T inside(UUID tenant, Supplier<T> work) {
    return TenantContext.<T, RuntimeException>call(TenantScope.wholeTenant(tenant), work::get);
  }

  <T> T read(Office office, Supplier<T> work) {
    return inside(office.tenant(), () -> transaction.execute(status -> work.get()));
  }

  long count(Office office, String table) {
    return read(
        office, () -> database.sql("select count(*) from " + table).query(Long.class).single());
  }

  List<String> states(Office office) {
    return read(
        office,
        () ->
            database
                .sql("select state from raw_file order by received_at, id")
                .query(String.class)
                .list());
  }

  List<Map<String, Object>> files(Office office) {
    return read(
        office,
        () -> database.sql("select * from raw_file order by received_at, id").query().listOfRows());
  }

  void untilRead(Office office) {
    Awaitility.await()
        .atMost(Duration.ofSeconds(30))
        .until(
            () ->
                states(office).stream()
                    .noneMatch(state -> state.equals("RECEIVED") || state.equals("PROCESSING")));
  }

  static byte[] answer(int number, String set) {
    return answer(number, set, false);
  }

  static byte[] answer(int number, String set, boolean asks) {
    return envelope(
        number,
        asks,
        "FA",
        "005010X231A1",
        """
        ST*999*0001*005010X231A1~
        AK1*HC*1*005010X222A1~
        AK2*837*%s*005010X222A1~
        IK5*A~
        AK9*A*1*1*1~
        SE*6*0001~
        """
            .formatted(set));
  }

  static byte[] authorization(int number, String asked, String decided) {
    String levels =
        asked
            .substring(asked.indexOf("HL*1*"), asked.indexOf("UM*"))
            .replaceAll("DMG[^~]*~\\s*", "")
            .replace("TRN*1", "TRN*2");
    return authorizationAnswer(number, levels + decided + "~\n");
  }

  static byte[] status(int number, String asked, String reported) {
    String levels =
        asked
            .substring(asked.indexOf("HL*1*"), asked.indexOf("REF*"))
            .replaceAll("DMG[^~]*~\\s*", "")
            .replace("TRN*1", "TRN*2");
    String claim =
        reported.contains("REF*EJ")
            ? ""
            : asked.substring(asked.indexOf("REF*EJ"), asked.indexOf("AMT*")) + "\n";
    String set =
        "ST*277*0001*005010X212~\nBHT*0010*08*ZZ*20261225*1015*DG~\n"
            + levels
            + reported
            + "~\n"
            + claim;
    return envelope(
        number, false, "HN", "005010X212", set + "SE*%d*0001~\n".formatted(set.split("~").length));
  }

  static byte[] authorizationAnswer(int number, String levels) {
    String set = "ST*278*0001*005010X217~\nBHT*0007*11*ZZ*20261225*1015*18~\n" + levels;
    return envelope(
        number, false, "HI", "005010X217", set + "SE*%d*0001~\n".formatted(set.split("~").length));
  }

  static byte[] envelope(int number, boolean asks, String kind, String version, String sets) {
    return envelope(number, asks, kind, version, sets, 1);
  }

  static byte[] envelope(
      int number, boolean asks, String kind, String version, String sets, int count) {
    return """
        ISA*00*          *00*          *ZZ*PAYERSIM       *ZZ*CLAIMBUOY      *261225*1015*^*00501*%09d*%d*T*:~
        GS*%s*PAYERSIM*CLAIMBUOY*20261225*1015*5*X*%s~
        %sGE*%d*5~
        IEA*1*%09d~
        """
        .formatted(number, asks ? 1 : 0, kind, version, sets, count, number)
        .getBytes(US_ASCII);
  }
}
