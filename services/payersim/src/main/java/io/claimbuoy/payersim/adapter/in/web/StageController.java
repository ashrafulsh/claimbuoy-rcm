package io.claimbuoy.payersim.adapter.in.web;

import io.claimbuoy.payersim.application.Mailbox;
import io.claimbuoy.payersim.application.Refusal;
import io.claimbuoy.payersim.application.Stage;
import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/sim/admin/{partner}")
class StageController {

  record Moved(
      String direction, String name, long size, long claims, Instant at, boolean confirmed) {}

  record Claim(
      String payerRef,
      String memberId,
      String pcn,
      String frequency,
      long chargeCents,
      boolean answered,
      Instant at) {}

  record Authorization(
      String trace,
      String route,
      String memberId,
      String services,
      String state,
      String number,
      Instant at) {}

  record Overview(
      String secret,
      String senderId,
      String receiverId,
      boolean rejectsEnvelopes,
      long waitingAnswers,
      List<Moved> files,
      List<Claim> claims,
      List<Authorization> authorizations) {}

  record SampleWish(Stage.Sample sample) {}

  record EnvelopeWish(boolean rejects) {}

  record Advanced(int answers) {}

  private static final Pattern PARTNER = Pattern.compile("[a-z0-9-]{1,40}");

  private final Stage stage;
  private final String key;

  StageController(Stage stage, @Value("${claimbuoy.mailbox-key}") String key) {
    this.stage = stage;
    this.key = key;
  }

  @PostMapping("/open")
  Overview open(@PathVariable String partner) {
    Mailbox.Overview known = stage.open(checked(partner));
    return new Overview(
        MailboxController.secretOf(key, partner),
        Stage.PRODUCT,
        Stage.SIMULATOR,
        known.rejectsEnvelopes(),
        known.waitingAnswers(),
        known.files().stream()
            .map(
                file ->
                    new Moved(
                        file.direction(),
                        file.name(),
                        file.size(),
                        file.claims(),
                        file.at(),
                        file.confirmed()))
            .toList(),
        stage.claims(partner).stream()
            .map(
                one ->
                    new Claim(
                        one.payerRef(),
                        one.memberId(),
                        one.pcn(),
                        one.frequency(),
                        one.chargeCents(),
                        one.answered(),
                        one.at()))
            .toList(),
        stage.authorizations(partner).stream()
            .map(
                one ->
                    new Authorization(
                        one.trace(),
                        one.route().name(),
                        one.memberId(),
                        one.services(),
                        one.state().name(),
                        one.number(),
                        one.at()))
            .toList());
  }

  @PostMapping("/samples")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void sample(@PathVariable String partner, @RequestBody SampleWish wish) {
    if (wish.sample() == null) {
      throw new Refusal(422, "sample-unknown", "Name the sample.");
    }
    stage.send(checked(partner), wish.sample());
  }

  @PostMapping("/again")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void again(@PathVariable String partner) {
    stage.sendLastAgain(checked(partner));
  }

  @PostMapping("/again-renumbered")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void againRenumbered(@PathVariable String partner) {
    stage.sendLastRenumbered(checked(partner));
  }

  @PostMapping("/envelopes")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void envelopes(@PathVariable String partner, @RequestBody EnvelopeWish wish) {
    stage.rejectEnvelopes(checked(partner), wish.rejects());
  }

  @PostMapping("/advance")
  Advanced advance(@PathVariable String partner) {
    return new Advanced(stage.advance(checked(partner)));
  }

  private static String checked(String partner) {
    if (!PARTNER.matcher(partner).matches()) {
      throw new Refusal(
          400, "partner-invalid", "A mailbox has 1 to 40 small letters, digits and dashes.");
    }
    return partner;
  }
}
