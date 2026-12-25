package io.claimbuoy.edi.adapter.in.web;

import io.claimbuoy.edi.adapter.in.web.generated.NewPartner;
import io.claimbuoy.edi.adapter.in.web.generated.Partner;
import io.claimbuoy.edi.adapter.in.web.generated.PartnerChange;
import io.claimbuoy.edi.adapter.in.web.generated.PartnerPage;
import io.claimbuoy.edi.adapter.in.web.generated.PartnerTest;
import io.claimbuoy.edi.adapter.in.web.generated.PartnersApi;
import io.claimbuoy.edi.application.Partners;
import io.claimbuoy.edi.domain.Partner.Details;
import io.claimbuoy.edi.domain.Partner.Status;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Page;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PartnerController implements PartnersApi {

  private static final UUID NOBODY = new UUID(0, 0);

  private final Partners partners;

  PartnerController(Partners partners) {
    this.partners = partners;
  }

  @Override
  public ResponseEntity<PartnerPage> listPartners(Integer limit, String cursor) {
    Page<io.claimbuoy.edi.domain.Partner> page = partners.page(cursor, limit);
    return ResponseEntity.ok(
        new PartnerPage(page.items().stream().map(PartnerController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Partner> addPartner(String idempotencyKey, NewPartner wanted) {
    return answer(
        HttpStatus.CREATED,
        partners.add(
            new Details(
                wanted.getName(),
                known(wanted.getPayerIds()),
                wanted.getSenderId(),
                wanted.getReceiverId(),
                wanted.getAddress(),
                number(wanted.getPollSeconds()),
                Status.ACTIVE),
            wanted.getSecret()));
  }

  @Override
  public ResponseEntity<Partner> getPartner(UUID id) {
    return answer(HttpStatus.OK, partners.get(id));
  }

  @Override
  public ResponseEntity<Partner> changePartner(UUID id, PartnerChange wanted, String ifMatch) {
    return answer(
        HttpStatus.OK,
        partners.change(
            id,
            ifMatch,
            new Details(
                wanted.getName(),
                known(wanted.getPayerIds()),
                wanted.getSenderId(),
                wanted.getReceiverId(),
                wanted.getAddress(),
                number(wanted.getPollSeconds()),
                wanted.getStatus() == null ? null : Status.valueOf(wanted.getStatus().name())),
            wanted.getSecret()));
  }

  @Override
  public ResponseEntity<PartnerTest> testPartner(UUID id) {
    Partners.Tested tested = partners.test(id);
    return ResponseEntity.ok(
        new PartnerTest(tested.reached(), tested.millis()).trouble(tested.trouble()));
  }

  private static List<UUID> known(List<UUID> payers) {
    return payers == null
        ? List.of()
        : payers.stream().map(payer -> Objects.requireNonNullElse(payer, NOBODY)).toList();
  }

  private static int number(Integer wanted) {
    return wanted == null ? -1 : wanted;
  }

  private static ResponseEntity<Partner> answer(
      HttpStatus status, io.claimbuoy.edi.domain.Partner partner) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(partner.version()))
        .body(shown(partner));
  }

  private static Partner shown(io.claimbuoy.edi.domain.Partner partner) {
    Details details = partner.details();
    return new Partner(
            partner.id(),
            details.name(),
            details.payerIds(),
            details.senderId(),
            details.receiverId(),
            details.address(),
            details.pollSeconds(),
            Partner.StatusEnum.valueOf(details.status().name()),
            partner.version())
        .lastContactAt(partner.lastContactAt())
        .trouble(partner.trouble());
  }
}
