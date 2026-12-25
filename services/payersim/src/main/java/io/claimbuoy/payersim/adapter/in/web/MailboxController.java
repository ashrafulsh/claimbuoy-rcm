package io.claimbuoy.payersim.adapter.in.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.claimbuoy.payersim.application.AuthorizationDesk;
import io.claimbuoy.payersim.application.Mailbox.Offered;
import io.claimbuoy.payersim.application.Mailbox.Taken;
import io.claimbuoy.payersim.application.PartnerDesk;
import io.claimbuoy.payersim.application.Refusal;
import io.claimbuoy.payersim.application.Signature;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/mailbox/{partner}")
class MailboxController {

  record Receipt(UUID receipt, String name, int controlNumber, String sha256, Instant receivedAt) {

    static Receipt of(Taken file) {
      return new Receipt(file.id(), file.name(), file.controlNumber(), file.sha256(), file.at());
    }
  }

  record Offer(UUID id, String name, long size, String sha256, Instant createdAt) {

    static Offer of(Offered file) {
      return new Offer(file.id(), file.name(), file.size(), file.sha256(), file.at());
    }
  }

  record Offers(List<Offer> files) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  record Standing(String state, Receipt receipt) {}

  static final String REPLAYED = "X-CB-Replayed";

  private static final int LARGEST = 20 * 1024 * 1024;
  private static final int LONGEST_QUESTION = 64 * 1024;
  private static final MediaType X12 = MediaType.parseMediaType("application/edi-x12");
  private static final MediaType FHIR = MediaType.parseMediaType("application/fhir+json");
  private static final Duration WINDOW = Duration.ofMinutes(5);
  private static final Pattern PARTNER = Pattern.compile("[a-z0-9-]{1,40}");
  private static final Pattern NAME = Pattern.compile("[A-Za-z0-9._-]{1,200}");
  private static final Pattern CONTROL_NUMBER = Pattern.compile("[0-9]{1,9}");
  private static final Pattern SECONDS = Pattern.compile("[0-9]{1,12}");

  private final PartnerDesk desk;
  private final AuthorizationDesk authorizations;
  private final String key;
  private final Clock clock;
  private final Map<String, Integer> arriving = new ConcurrentHashMap<>();

  MailboxController(
      PartnerDesk desk,
      AuthorizationDesk authorizations,
      @Value("${claimbuoy.mailbox-key}") String key,
      Clock clock) {
    this.desk = desk;
    this.authorizations = authorizations;
    this.key = key;
    this.clock = clock;
  }

  static String secretOf(String key, String partner) {
    return Signature.hmac(key, partner);
  }

  @PutMapping("/in/{name}")
  ResponseEntity<Receipt> take(
      @PathVariable String partner, @PathVariable String name, HttpServletRequest request)
      throws IOException {
    requireName(name);
    PartnerDesk.Receipt receipt;
    arriving.merge(partner, 1, Integer::sum);
    try {
      byte[] body = request.getInputStream().readNBytes(LARGEST + 1);
      if (body.length > LARGEST) {
        throw new Refusal(413, "file-too-large", "A file may have at most 20 MB.");
      }
      requireSignature(partner, request, body);
      receipt = desk.take(partner, name, body);
    } finally {
      arriving.computeIfPresent(partner, (ignored, count) -> count == 1 ? null : count - 1);
    }
    return receipt.replayed()
        ? ResponseEntity.ok().header(REPLAYED, "true").body(Receipt.of(receipt.file()))
        : ResponseEntity.status(HttpStatus.CREATED).body(Receipt.of(receipt.file()));
  }

  @GetMapping("/in/status")
  Standing standing(
      @PathVariable String partner,
      @RequestParam(required = false) String isa,
      @RequestParam(required = false) String name,
      HttpServletRequest request) {
    requireSignature(partner, request, new byte[0]);
    if ((isa == null) == (name == null) || isa != null && !CONTROL_NUMBER.matcher(isa).matches()) {
      throw new Refusal(400, "question-unclear", "Ask with isa or with name.");
    }
    boolean isArriving = arriving.containsKey(partner);
    Optional<Taken> file =
        isa == null ? desk.byName(partner, name) : desk.byNumber(partner, Integer.parseInt(isa));
    return file.map(taken -> new Standing("RECEIVED", Receipt.of(taken)))
        .orElseGet(() -> new Standing(isArriving ? "RECEIVING" : "NOT_RECEIVED", null));
  }

  @GetMapping("/out")
  Offers offered(@PathVariable String partner, HttpServletRequest request) {
    requireSignature(partner, request, new byte[0]);
    return new Offers(desk.offered(partner).stream().map(Offer::of).toList());
  }

  @GetMapping("/out/{id}")
  ResponseEntity<byte[]> content(
      @PathVariable String partner, @PathVariable UUID id, HttpServletRequest request) {
    requireSignature(partner, request, new byte[0]);
    return ResponseEntity.ok()
        .contentType(MediaType.APPLICATION_OCTET_STREAM)
        .body(desk.content(partner, id));
  }

  @PostMapping("/realtime")
  ResponseEntity<byte[]> ask(@PathVariable String partner, HttpServletRequest request)
      throws IOException {
    byte[] body = question(partner, request);
    return ResponseEntity.ok().contentType(X12).body(desk.ask(partner, body));
  }

  @PostMapping({"/fhir/Claim/$submit", "/fhir/Claim/$inquire"})
  ResponseEntity<byte[]> authorize(@PathVariable String partner, HttpServletRequest request)
      throws IOException {
    byte[] body = question(partner, request);
    return authorizations
        .askFhir(partner, body)
        .map(answer -> ResponseEntity.ok().contentType(FHIR).body(answer))
        .orElseGet(
            () ->
                ResponseEntity.unprocessableContent()
                    .contentType(FHIR)
                    .body(authorizations.notUnderstood()));
  }

  private byte[] question(String partner, HttpServletRequest request) throws IOException {
    byte[] body = request.getInputStream().readNBytes(LONGEST_QUESTION + 1);
    if (body.length > LONGEST_QUESTION) {
      throw new Refusal(413, "question-too-large", "A question may have at most 64 KB.");
    }
    requireSignature(partner, request, body);
    return body;
  }

  @PostMapping("/out/{id}/confirm")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void confirm(@PathVariable String partner, @PathVariable UUID id, HttpServletRequest request) {
    requireSignature(partner, request, new byte[0]);
    desk.confirm(partner, id);
  }

  private static void requireName(String name) {
    if (!NAME.matcher(name).matches()) {
      throw new Refusal(400, "name-invalid", "A name has letters, digits, dots and dashes.");
    }
  }

  private void requireSignature(String partner, HttpServletRequest request, byte[] body) {
    String timestamp = request.getHeader("X-CB-Timestamp");
    String query = request.getQueryString();
    String path = request.getRequestURI() + (query == null ? "" : "?" + query);
    if (!PARTNER.matcher(partner).matches()
        || timestamp == null
        || !SECONDS.matcher(timestamp).matches()
        || Duration.between(Instant.ofEpochSecond(Long.parseLong(timestamp)), clock.instant())
                .abs()
                .compareTo(WINDOW)
            > 0
        || !Signature.isRight(
            Signature.of(
                secretOf(key, partner),
                timestamp,
                request.getMethod(),
                path,
                Signature.sha256(body)),
            request.getHeader("X-CB-Signature"))) {
      throw new Refusal(401, "signature-invalid", "The signature or its time is not right.");
    }
  }
}
