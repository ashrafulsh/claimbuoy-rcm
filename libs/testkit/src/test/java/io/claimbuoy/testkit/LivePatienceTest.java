package io.claimbuoy.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class LivePatienceTest {

  private static final Pattern IN_A_SERVICE = Pattern.compile("live-patience: (PT\\d+S)");
  private static final Pattern AT_THE_EDGE =
      Pattern.compile(
          "eligibility-checks,/api/billing/v1/claims/\\{id}/status-inquiries\\n\\s+metadata:\\n\\s+response-timeout: (\\d+)");
  private static final Pattern IN_THE_BROWSER = Pattern.compile("PAYER_TIME_LIMIT = ([\\d_]+)");

  @Test
  void aPayerHasTwentySecondsAndEveryCallerWaitsLongerThanTheOneItCalls() throws IOException {
    Duration exchange =
        Duration.parse(in("services/edi/src/main/resources/application.yaml", IN_A_SERVICE));
    Duration billing =
        Duration.parse(in("services/billing/src/main/resources/application.yaml", IN_A_SERVICE));
    Duration edge = millis(in("services/edge/src/main/resources/application.yaml", AT_THE_EDGE));
    Duration browser = millis(in("web/src/api/request.ts", IN_THE_BROWSER));

    assertThat(exchange).isEqualTo(Duration.ofSeconds(20));
    assertThat(billing).isGreaterThan(exchange);
    assertThat(edge).isGreaterThan(billing);
    assertThat(browser).isGreaterThan(edge);
  }

  private static Duration millis(String number) {
    return Duration.ofMillis(Long.parseLong(number.replace("_", "")));
  }

  private static String in(String file, Pattern wanted) throws IOException {
    Matcher found = wanted.matcher(Files.readString(PinnedImages.REPOSITORY.resolve(file)));
    assertThat(found.find()).as(file).isTrue();
    return found.group(1);
  }
}
