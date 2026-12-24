package io.claimbuoy.platform.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class VerifyChainsIT extends AuditTest {

  @Autowired private JdbcConnectionDetails details;
  @Autowired private Environment secrets;
  @TempDir private Path folder;

  @Test
  void supportSeesWholeChainsAndServicesThatNeverRan() {
    rename(3);

    assertThat(run(true, VerifyChains.SERVICES))
        .isEqualTo(
            """
            anchors: none
            NONE billing has not run yet
            NONE edi has not run yet
            OK ledger %s 3
            NONE insight has not run yet
            """
                .formatted(tenant));
  }

  @Test
  void theFirstChangedEntryIsNamed() {
    rename(3);
    asOwner("update audit_log set actor_id = null where seq = 2");

    assertThat(run(false, List.of("ledger"))).endsWith("BROKEN ledger " + tenant + " at 2\n");
  }

  @Test
  void aLostChainIsBrokenWhenAnAnchorKnowsIt() {
    anchored("ledger");

    assertThat(run(false, List.of("ledger")))
        .isEqualTo("anchors: 1\nBROKEN ledger " + tenant + " at 1\n");
  }

  @Test
  void aServiceThatLostItsTablesIsBrokenAndTheNextOneIsStillChecked() {
    rename(3);
    anchored("edi");

    assertThat(run(false, List.of("edi", "ledger")))
        .isEqualTo("anchors: 1\nBROKEN edi %1$s at 1\nOK ledger %1$s 3\n".formatted(tenant));
  }

  private void anchored(String service) {
    new Anchors(folder.toString())
        .write(
            LocalDate.of(2027, 1, 4),
            List.of(new AuditVerifier.Anchor(service, tenant, 9, "ab".repeat(32))));
  }

  private String run(boolean whole, List<String> services) {
    ByteArrayOutputStream said = new ByteArrayOutputStream();
    VerifyChains command =
        new VerifyChains(
            name ->
                new SingleConnectionDataSource(
                    details.getJdbcUrl().replace("/ledger", "/" + name),
                    name + "_support",
                    secrets.getRequiredProperty("postgres_" + name + "_support"),
                    true),
            new Anchors(folder.toString()),
            new PrintStream(said, true, StandardCharsets.UTF_8));
    assertThat(command.run(services, "", tenant)).isEqualTo(whole);
    return said.toString(StandardCharsets.UTF_8);
  }
}
