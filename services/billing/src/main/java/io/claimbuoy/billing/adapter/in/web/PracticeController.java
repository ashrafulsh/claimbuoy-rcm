package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.Address;
import io.claimbuoy.billing.adapter.in.web.generated.MaskedTaxId;
import io.claimbuoy.billing.adapter.in.web.generated.NewPractice;
import io.claimbuoy.billing.adapter.in.web.generated.Practice;
import io.claimbuoy.billing.adapter.in.web.generated.PracticeAddress;
import io.claimbuoy.billing.adapter.in.web.generated.PracticeChange;
import io.claimbuoy.billing.adapter.in.web.generated.PracticePage;
import io.claimbuoy.billing.adapter.in.web.generated.PracticeStatus;
import io.claimbuoy.billing.adapter.in.web.generated.PracticesApi;
import io.claimbuoy.billing.adapter.in.web.generated.TaxId;
import io.claimbuoy.billing.application.PracticeAddresses;
import io.claimbuoy.billing.application.Practices;
import io.claimbuoy.billing.application.TaxIds;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Page;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PracticeController implements PracticesApi {

  private final Practices practices;
  private final TaxIds taxIds;
  private final PracticeAddresses addresses;

  PracticeController(Practices practices, TaxIds taxIds, PracticeAddresses addresses) {
    this.practices = practices;
    this.taxIds = taxIds;
    this.addresses = addresses;
  }

  @Override
  public ResponseEntity<PracticePage> listPractices(Integer limit, String cursor) {
    Page<io.claimbuoy.billing.domain.Practice> page = practices.page(cursor, limit);
    return ResponseEntity.ok(
        new PracticePage(page.items().stream().map(PracticeController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<Practice> addPractice(String idempotencyKey, NewPractice wanted) {
    return answer(
        HttpStatus.CREATED,
        practices.add(wanted.getCode(), wanted.getName(), wanted.getNpi(), wanted.getTimeZone()));
  }

  @Override
  public ResponseEntity<Practice> getPractice(UUID id) {
    return answer(HttpStatus.OK, practices.get(id));
  }

  @Override
  public ResponseEntity<Practice> changePractice(UUID id, PracticeChange wanted, String ifMatch) {
    PracticeStatus status = wanted.getStatus();
    return answer(
        HttpStatus.OK,
        practices.change(
            id,
            ifMatch,
            wanted.getName(),
            wanted.getNpi(),
            wanted.getTimeZone(),
            status == null
                ? null
                : io.claimbuoy.billing.domain.Practice.Status.valueOf(status.name())));
  }

  @Override
  public ResponseEntity<MaskedTaxId> getTaxId(UUID id) {
    return ResponseEntity.ok(new MaskedTaxId().masked(taxIds.masked(id).orElse(null)));
  }

  @Override
  public ResponseEntity<MaskedTaxId> changeTaxId(UUID id, TaxId wanted) {
    return ResponseEntity.ok(new MaskedTaxId().masked(taxIds.change(id, wanted.getTaxId())));
  }

  @Override
  public ResponseEntity<TaxId> readTaxId(UUID id) {
    return ResponseEntity.ok(new TaxId(taxIds.full(id)));
  }

  @Override
  public ResponseEntity<PracticeAddress> getPracticeAddress(UUID id) {
    return ResponseEntity.ok(
        new PracticeAddress().address(addresses.of(id).map(PatientController::shown).orElse(null)));
  }

  @Override
  public ResponseEntity<PracticeAddress> changePracticeAddress(UUID id, Address wanted) {
    return ResponseEntity.ok(
        new PracticeAddress()
            .address(
                PatientController.shown(addresses.change(id, PatientController.address(wanted)))));
  }

  private static ResponseEntity<Practice> answer(
      HttpStatus status, io.claimbuoy.billing.domain.Practice practice) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(practice.version()))
        .body(shown(practice));
  }

  private static Practice shown(io.claimbuoy.billing.domain.Practice practice) {
    return new Practice(
        practice.id(),
        practice.code(),
        practice.name(),
        practice.npi(),
        practice.timeZone(),
        PracticeStatus.valueOf(practice.status().name()),
        practice.version());
  }
}
