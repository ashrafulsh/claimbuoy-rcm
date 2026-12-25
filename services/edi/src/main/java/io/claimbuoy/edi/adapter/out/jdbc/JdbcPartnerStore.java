package io.claimbuoy.edi.adapter.out.jdbc;

import io.claimbuoy.edi.application.PartnerStore;
import io.claimbuoy.edi.domain.ControlNumbers;
import io.claimbuoy.edi.domain.Partner;
import io.claimbuoy.edi.domain.Partner.Details;
import io.claimbuoy.platform.crypto.FieldCipher;
import io.claimbuoy.platform.crypto.SealedColumn;
import io.claimbuoy.platform.crypto.SensitiveStringConverter;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Problems;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class JdbcPartnerStore implements PartnerStore {

  private static final String SELECT =
      """
      select id, name, payer_ids, sender_id, receiver_id, base_url, poll_seconds, status,
             last_contact_at, trouble, version
        from partner
      """;

  private final JdbcClient database;
  private final FieldCipher cipher;
  private final SealedColumn secret;
  private final SensitiveStringConverter bytes = new SensitiveStringConverter();

  JdbcPartnerStore(JdbcClient database, FieldCipher cipher, SealedColumn partnerSecret) {
    this.database = database;
    this.cipher = cipher;
    this.secret = partnerSecret;
  }

  @Override
  public Partner add(Details details, String key) {
    UUID id = UUID.randomUUID();
    whileNamesAreOnce(
        () ->
            database
                .sql(
                    """
                    insert into partner
                      (id, tenant_id, name, payer_ids, sender_id, receiver_id, base_url,
                       secret_enc, poll_seconds, status, created_by)
                    values (:id, :tenant, :name, :payers, :sender, :receiver, :address, :secret,
                            :seconds, :status, :actor)
                    """)
                .params(columns(id, details))
                .param("tenant", TenantContext.require().tenant())
                .param("actor", TenantContext.require().actor())
                .param("secret", sealed(id, key))
                .update());
    return find(id).orElseThrow();
  }

  @Override
  public Partner save(Partner partner, String newKey) {
    int saved =
        whileNamesAreOnce(
            () ->
                database
                    .sql(
                        """
                        update partner
                           set name = :name, payer_ids = :payers, sender_id = :sender,
                               receiver_id = :receiver, base_url = :address,
                               poll_seconds = :seconds, status = :status,
                               secret_enc = coalesce(cast(:secret as bytea), secret_enc),
                               next_poll_at = now(), trouble = null, version = version + 1
                         where id = :id and version = :version
                        """)
                    .params(columns(partner.id(), partner.details()))
                    .param("secret", newKey == null ? null : sealed(partner.id(), newKey))
                    .param("version", partner.version())
                    .update());
    if (saved == 0) {
      throw new OptimisticLockingFailureException("partner");
    }
    return find(partner.id()).orElseThrow();
  }

  @Override
  public Optional<Partner> find(UUID id) {
    return database
        .sql(SELECT + " where id = :id")
        .param("id", id)
        .query(JdbcPartnerStore::partner)
        .optional();
  }

  @Override
  public Optional<Partner> ofPayer(UUID payer) {
    return database
        .sql(
            SELECT
                + " where status = 'ACTIVE' and payer_ids @> array[:payer]::uuid[] order by id limit 1")
        .param("payer", payer)
        .query(JdbcPartnerStore::partner)
        .optional();
  }

  @Override
  public Optional<String> secret(UUID id) {
    return database
        .sql("select secret_enc from partner where id = :id")
        .param("id", id)
        .query((row, number) -> row.getBytes(1))
        .optional()
        .map(stored -> cipher.open(secret, id, bytes.convertToEntityAttribute(stored)));
  }

  @Override
  public List<Partner> after(UUID last, int most) {
    return database
        .sql(
            SELECT
                + """
                   where cast(:last as uuid) is null or id < cast(:last as uuid)
                   order by id desc limit :most
                  """)
        .param("last", Objects.toString(last, null))
        .param("most", most)
        .query(JdbcPartnerStore::partner)
        .list();
  }

  @Override
  public boolean payersExist(List<UUID> payers) {
    return database
            .sql("select count(*) from payer_ref where payer_id = any (:ids)")
            .param("ids", payers.toArray(UUID[]::new))
            .query(Integer.class)
            .single()
        == payers.size();
  }

  @Override
  public List<UUID> due(Instant now, Instant until) {
    return database
        .sql(
            """
            update partner
               set next_poll_at = cast(:now as timestamptz) + poll_seconds * interval '1 second', polled_until = :until
             where id in (
               select id from partner
                where status = 'ACTIVE' and next_poll_at <= :now
                  and (polled_until is null or polled_until <= :now)
                order by next_poll_at limit 100 for update skip locked)
            returning id
            """)
        .param("now", Timestamp.from(now))
        .param("until", Timestamp.from(until))
        .query(UUID.class)
        .list();
  }

  @Override
  public void polled(UUID id) {
    database.sql("update partner set polled_until = null where id = :id").param("id", id).update();
  }

  @Override
  public void contacted(UUID id, Instant at) {
    database
        .sql("update partner set last_contact_at = :at, trouble = null where id = :id")
        .param("at", Timestamp.from(at))
        .param("id", id)
        .update();
  }

  @Override
  public void troubled(UUID id, String trouble) {
    database
        .sql("update partner set trouble = :trouble where id = :id")
        .param("trouble", trouble)
        .param("id", id)
        .update();
  }

  @Override
  public Optional<Instant> oldestContact() {
    return database
        .sql(
            """
            select min(coalesce(last_contact_at, created_at)) as since from partner
             where status = 'ACTIVE'
            """)
        .query((row, number) -> Optional.ofNullable(row.getTimestamp("since")))
        .single()
        .map(Timestamp::toInstant);
  }

  @Override
  public ControlNumbers take(UUID partner, Counter counter, int count) {
    int last =
        database
            .sql(
                """
                insert into control_counter as counter (tenant_id, partner_id, kind, last)
                values (:tenant, :partner, :kind, :count)
                on conflict (partner_id, kind)
                  do update set last = (counter.last + :count - 1) % :greatest + 1
                returning last
                """)
            .param("tenant", TenantContext.require().tenant())
            .param("partner", partner)
            .param("kind", counter.name())
            .param("count", count)
            .param("greatest", ControlNumbers.GREATEST)
            .query(Integer.class)
            .single();
    return new ControlNumbers(last, count);
  }

  private byte[] sealed(UUID id, String key) {
    return bytes.convertToDatabaseColumn(cipher.seal(secret, id, key));
  }

  private static Map<String, Object> columns(UUID id, Details details) {
    Map<String, Object> columns = new HashMap<>();
    columns.put("id", id);
    columns.put("name", details.name());
    columns.put("payers", details.payerIds().toArray(UUID[]::new));
    columns.put("sender", details.senderId());
    columns.put("receiver", details.receiverId());
    columns.put("address", details.address());
    columns.put("seconds", details.pollSeconds());
    columns.put("status", details.status().name());
    return columns;
  }

  private static <T> T whileNamesAreOnce(Supplier<T> write) {
    try {
      return write.get();
    } catch (DuplicateKeyException taken) {
      String detail = "Another partner has this name.";
      throw Problems.faults("name-taken", detail, List.of(new Problems.Fault("#/name", detail)));
    }
  }

  private static Partner partner(ResultSet row, int number) throws SQLException {
    Timestamp contact = row.getTimestamp("last_contact_at");
    return new Partner(
        row.getObject("id", UUID.class),
        new Details(
            row.getString("name"),
            List.of((UUID[]) row.getArray("payer_ids").getArray()),
            row.getString("sender_id"),
            row.getString("receiver_id"),
            row.getString("base_url"),
            row.getInt("poll_seconds"),
            Partner.Status.valueOf(row.getString("status"))),
        contact == null ? null : contact.toInstant(),
        row.getString("trouble"),
        row.getInt("version"));
  }
}
