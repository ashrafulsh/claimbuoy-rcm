package io.claimbuoy.edi.adapter.out.billing;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static org.assertj.core.api.Assertions.assertThat;

import com.imsweb.x12.reader.X12Reader.FileType;
import io.claimbuoy.edi.application.SubmissionContents.Leaving;
import io.claimbuoy.edi.application.SubmissionContents.Part;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import io.claimbuoy.testkit.SignedTokens;
import io.claimbuoy.x12.ClaimFile;
import io.claimbuoy.x12.ClaimFileWriter;
import io.claimbuoy.x12.Envelope;
import io.claimbuoy.x12.X12Event;
import io.claimbuoy.x12.X12Event.SubmittedClaim;
import io.claimbuoy.x12.X12Reader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.RestClient;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

class ClaimFileContentTest {

  @ParameterizedTest
  @CsvSource({"gv-01, 15000, 1", "gv-02, 24000, 2"})
  void anEncounterBecomesTheExpectedFile(String name, long cents, int lines) throws IOException {
    String written = written(leaving(name));

    assertThat(written.split("~")).containsExactly(resource(name + ".txt").strip().split("~\\n?"));
    List<X12Event> read = new ArrayList<>();
    new X12Reader().read(new ByteArrayInputStream(written.getBytes(US_ASCII)), read::add);
    assertThat(read)
        .filteredOn(SubmittedClaim.class::isInstance)
        .singleElement()
        .satisfies(
            event -> {
              assertThat(((SubmittedClaim) event).claim().totalCents()).isEqualTo(cents);
              assertThat(((SubmittedClaim) event).claim().lines()).hasSize(lines);
            });
    assertThat(faults(written)).isEmpty();
  }

  private static List<Leaving> leaving(String name) throws IOException {
    UUID batch = UUID.randomUUID();
    SignedTokens.LOCAL.submissions(
        batch,
        null,
        JsonMapper.shared()
            .readValue(resource(name + ".json"), new TypeReference<Map<String, Object>>() {}));
    Map<String, String> places = SignedTokens.LOCAL.grantsSettings();
    BillingContents contents =
        new BillingContents(
            new BillingClient(
                RestClient.builder(),
                "http://" + places.get("BILLING_ADDRESS"),
                places.get("KEYCLOAK_ADDRESS") + "/realms/claimbuoy",
                "a secret",
                Clock.systemUTC()));
    Part part =
        TenantContext.<Part, RuntimeException>call(
            TenantScope.wholeTenant(UUID.randomUUID()), () -> contents.of(batch, null));
    assertThat(part.next()).isNull();
    return part.claims();
  }

  private static String written(List<Leaving> claims) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    new ClaimFileWriter()
        .write(
            out,
            new ClaimFile(
                new Envelope(
                    "CLAIMBUOY", "PAYERSIM", LocalDateTime.of(2026, 12, 24, 9, 30), 41, false),
                41,
                1,
                new ClaimFile.Header(
                    "ZZBATCH1", "Quillfeather Billing (DEMO)", "CLAIM DESK", "5555550100", "Demo"),
                claims.stream().map(Leaving::content).toList()));
    return out.toString(US_ASCII);
  }

  private static List<String> faults(String text) throws IOException {
    var reader =
        new com.imsweb.x12.reader.X12Reader(
            FileType.ANSI837_5010_X222, new ByteArrayInputStream(text.getBytes(US_ASCII)));
    return Stream.concat(reader.getFatalErrors().stream(), reader.getErrors().stream()).toList();
  }

  private static String resource(String name) throws IOException {
    try (InputStream found = ClaimFileContentTest.class.getResourceAsStream("/claims/" + name)) {
      return new String(found.readAllBytes(), US_ASCII);
    }
  }
}
