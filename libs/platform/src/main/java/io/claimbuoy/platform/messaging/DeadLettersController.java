package io.claimbuoy.platform.messaging;

import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/${spring.application.name}/v1/platform/dead-letters")
class DeadLettersController {

  record Discard(String reason) {}

  private static final Logger LOG = LoggerFactory.getLogger(DeadLettersController.class);
  private static final Pattern REASON = Pattern.compile("\\P{Cntrl}{10,500}");

  private final DeadLetters letters;

  DeadLettersController(DeadLetters letters) {
    this.letters = letters;
  }

  @GetMapping
  Page<DeadLetter> listDeadLetters(
      @RequestParam(required = false) String state,
      @RequestParam(required = false) Integer limit,
      @RequestParam(required = false) String cursor) {
    return letters.list(state, limit, cursor);
  }

  @PostMapping("/{id}/replay")
  ResponseEntity<Void> replayDeadLetter(@PathVariable String id) {
    String tenant = letters.replay(id);
    LOG.atInfo()
        .addKeyValue("actor", TenantContext.require().actor())
        .addKeyValue("letter", id)
        .addKeyValue("tenant", tenant)
        .log("a replay was asked for");
    return ResponseEntity.accepted().build();
  }

  @PostMapping("/{id}/discard")
  ResponseEntity<Void> discardDeadLetter(@PathVariable String id, @RequestBody Discard discard) {
    new Faults()
        .matches(discard.reason(), REASON, "#/reason", "Write 10 to 500 characters on one line.")
        .raise();
    String tenant = letters.discard(id, discard.reason());
    LOG.atInfo()
        .addKeyValue("actor", TenantContext.require().actor())
        .addKeyValue("letter", id)
        .addKeyValue("tenant", tenant)
        .log("a dead letter was discarded");
    return ResponseEntity.noContent().build();
  }

  @ExceptionHandler
  ProblemDetail brokerAway(AmqpException away) {
    LOG.warn("the dead jobs cannot be reached", away);
    return Problems.of(
        HttpStatus.SERVICE_UNAVAILABLE,
        "broker-unavailable",
        "The message broker cannot be reached. Try again in a moment.");
  }
}
