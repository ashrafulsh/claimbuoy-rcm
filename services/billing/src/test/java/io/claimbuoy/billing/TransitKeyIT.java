package io.claimbuoy.billing;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import io.claimbuoy.billing.Api.Answer;
import io.claimbuoy.platform.crypto.SealedPayload;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.ServiceKeys;
import io.claimbuoy.testkit.SignedTokens;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.ByteBuffer;
import java.security.spec.MGF1ParameterSpec;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;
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

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ContextConfiguration(initializers = BillingServices.class)
class TransitKeyIT {

  @LocalServerPort private int port;
  @Autowired private JdbcClient database;
  @Autowired private PlatformTransactionManager transactions;
  @Autowired private SealedPayload payloads;
  @Autowired private MeterRegistry metrics;

  private Office office;

  @BeforeEach
  void openAnOffice() {
    office = new Office(database, transactions);
  }

  @Test
  void theLedgerOpensASealedEventWithItsPrivateKeyOnly() throws Exception {
    UUID patient = UUID.randomUUID();
    ByteBuffer sealed =
        ByteBuffer.wrap(
            Base64.getDecoder()
                .decode(
                    TenantContext.<String, RuntimeException>call(
                        TenantScope.wholeTenant(office.tenant),
                        () ->
                            payloads.seal(
                                "PatientChanged", patient, Map.of("lastName", "Quimby")))));
    assertThat(sealed.get()).isEqualTo((byte) 1);
    int version = sealed.getInt();

    Answer answer = ask("ledger", version);

    assertThat(answer.status()).isEqualTo(200);
    Cipher unwrap = Cipher.getInstance("RSA/ECB/OAEPPadding");
    unwrap.init(
        Cipher.DECRYPT_MODE,
        ServiceKeys.LOCAL.privateKeyOf("ledger"),
        new OAEPParameterSpec(
            "SHA-256",
            "MGF1",
            MGF1ParameterSpec.SHA256,
            new PSource.PSpecified(("transit|" + office.tenant + "|" + version).getBytes(UTF_8))));
    byte[] key = unwrap.doFinal(Base64.getDecoder().decode(answer.body().path("key").asString()));
    byte[] nonce = new byte[12];
    sealed.get(nonce);
    byte[] hidden = new byte[sealed.remaining()];
    sealed.get(hidden);
    Cipher open = Cipher.getInstance("AES/GCM/NoPadding");
    open.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
    open.updateAAD(("event|PatientChanged|sealed|" + patient).getBytes(UTF_8));
    assertThat(new String(open.doFinal(hidden), UTF_8)).isEqualTo("{\"lastName\":\"Quimby\"}");
  }

  @Test
  void eachReadOfTheKeyIsRecordedWithTheServiceThatRead() {
    assertThat(ask("insight", 1).status()).isEqualTo(200);

    assertThat(trail()).containsExactly("TRANSIT_KEY_READ SERVICE claimbuoy-insight 1");
  }

  @Test
  void otherServicesAndUnknownVersionsGetNothing() {
    assertThat(ask("edi", 1).status()).isEqualTo(403);
    double unreadable = unreadable();
    assertThat(ask("ledger", 7).status()).isEqualTo(404);
    assertThat(unreadable()).as("a wrong question is no damaged value").isEqualTo(unreadable);
    assertThat(ask("ledger", 0).status()).isEqualTo(400);
  }

  private Answer ask(String service, int version) {
    return new Api(port, SignedTokens.LOCAL.service(service))
        .send(
            "GET",
            "/internal/v1/keys/transit/" + version,
            "",
            "X-CB-Tenant",
            office.tenant.toString(),
            "X-CB-Client",
            "203.0.113.9");
  }

  private double unreadable() {
    return metrics.get("cb.sealed.unreadable").counter().count();
  }

  private List<String> trail() {
    return TenantContext.<List<String>, RuntimeException>call(
        TenantScope.wholeTenant(office.tenant),
        () ->
            new TransactionTemplate(transactions)
                .execute(
                    status ->
                        database
                            .sql(
                                """
                                select concat_ws(' ', action, actor_kind, detail ->> 'client',
                                                 detail ->> 'version', host(source_ip))
                                  from audit_log order by seq
                                """)
                            .query(String.class)
                            .list()));
  }
}
