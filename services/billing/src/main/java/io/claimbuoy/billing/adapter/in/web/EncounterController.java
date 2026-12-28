package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.BadRow;
import io.claimbuoy.billing.adapter.in.web.generated.ChargeLine;
import io.claimbuoy.billing.adapter.in.web.generated.Encounter;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterContent;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterHead;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterNote;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterNotes;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterPage;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterQuestion;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterRow;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterState;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterTab;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterVoid;
import io.claimbuoy.billing.adapter.in.web.generated.EncounterVoidReason;
import io.claimbuoy.billing.adapter.in.web.generated.EncountersApi;
import io.claimbuoy.billing.adapter.in.web.generated.EncountersLoaded;
import io.claimbuoy.billing.adapter.in.web.generated.KeptChargeLine;
import io.claimbuoy.billing.adapter.in.web.generated.ListedPrice;
import io.claimbuoy.billing.adapter.in.web.generated.NewEncounter;
import io.claimbuoy.billing.adapter.in.web.generated.OftenUsedCodes;
import io.claimbuoy.billing.adapter.in.web.generated.OftenUsedCodesItemsInner;
import io.claimbuoy.billing.application.EncounterImports;
import io.claimbuoy.billing.application.EncounterStore.Filter;
import io.claimbuoy.billing.application.EncounterStore.Shown;
import io.claimbuoy.billing.application.EncounterStore.Tab;
import io.claimbuoy.billing.application.Encounters;
import io.claimbuoy.billing.application.Voids;
import io.claimbuoy.billing.domain.ChargeNote;
import io.claimbuoy.billing.domain.Encounter.Charges;
import io.claimbuoy.billing.domain.Encounter.KeptLine;
import io.claimbuoy.billing.domain.Encounter.State;
import io.claimbuoy.billing.domain.Encounter.WantedLine;
import io.claimbuoy.platform.files.SentFile;
import io.claimbuoy.platform.web.EntityTags;
import io.claimbuoy.platform.web.Faults;
import io.claimbuoy.platform.web.Page;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.IntStream;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class EncounterController implements EncountersApi {

  private static final String NO_GAPS = "Send a list without empty places.";

  private final Encounters encounters;
  private final Voids voids;
  private final EncounterImports imports;
  private final io.claimbuoy.billing.application.EncounterNotes notes;

  EncounterController(
      Encounters encounters,
      Voids voids,
      EncounterImports imports,
      io.claimbuoy.billing.application.EncounterNotes notes) {
    this.encounters = encounters;
    this.voids = voids;
    this.imports = imports;
    this.notes = notes;
  }

  @Override
  public ResponseEntity<EncounterPage> listEncounters(
      UUID practiceId, UUID patientId, EncounterTab tab, Integer limit, String cursor) {
    Page<Shown> page =
        encounters.page(
            new Filter(tab == null ? Tab.ALL : Tab.valueOf(tab.name()), practiceId, patientId),
            limit,
            cursor);
    return ResponseEntity.ok(
        new EncounterPage(page.items().stream().map(EncounterController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<EncounterHead> addEncounter(String idempotencyKey, NewEncounter wanted) {
    EncounterContent content = checked(wanted.getContent(), "#/content");
    return head(
        HttpStatus.CREATED,
        encounters.add(
            new Encounters.Visit(
                wanted.getPracticeId(), wanted.getPatientId(), wanted.getParentId()),
            content.getProviderId(),
            charges(content)));
  }

  @Override
  public ResponseEntity<Encounter> getEncounter(UUID id) {
    Encounters.Detail detail = encounters.view(id);
    return ResponseEntity.ok()
        .eTag(EntityTags.of(detail.encounter().version()))
        .body(shown(detail));
  }

  @Override
  public ResponseEntity<EncounterHead> saveEncounter(
      UUID id, EncounterContent wanted, String ifMatch) {
    EncounterContent content = checked(wanted, "#");
    return head(
        HttpStatus.OK, encounters.save(id, ifMatch, content.getProviderId(), charges(content)));
  }

  @Override
  public ResponseEntity<EncounterHead> finalizeEncounter(UUID id, String ifMatch) {
    return head(HttpStatus.OK, encounters.finish(id, ifMatch));
  }

  @Override
  public ResponseEntity<EncounterHead> voidEncounter(
      UUID id, EncounterVoidReason why, String ifMatch) {
    return head(HttpStatus.OK, voids.makeVoid(id, ifMatch, why.getReason()));
  }

  @Override
  public ResponseEntity<EncounterHead> approveEncounterVoid(UUID id, String ifMatch) {
    return head(HttpStatus.OK, voids.agree(id, ifMatch));
  }

  @Override
  public ResponseEntity<EncounterNotes> noteEncounter(EncounterQuestion wanted) {
    EncounterContent content = checked(wanted.getContent(), "#/content");
    var seen = notes.of(wanted.getPatientId(), charges(content));
    return ResponseEntity.ok(
        new EncounterNotes(
                IntStream.range(0, seen.listed().size())
                    .filter(at -> seen.listed().get(at) != null)
                    .mapToObj(at -> new ListedPrice(at, seen.listed().get(at)))
                    .toList(),
                seen.notes().stream().map(EncounterController::shown).toList())
            .payerName(seen.payer()));
  }

  @Override
  public ResponseEntity<OftenUsedCodes> listOftenUsedCodes(UUID providerId) {
    return ResponseEntity.ok(
        new OftenUsedCodes(
            notes.often(providerId).stream()
                .map(one -> new OftenUsedCodesItemsInner(one.code(), one.description()))
                .toList()));
  }

  @Override
  public ResponseEntity<EncountersLoaded> loadEncounters(InputStreamResource body) {
    EncounterImports.Loaded loaded = SentFile.read(body, imports::load);
    return ResponseEntity.ok(
        new EncountersLoaded(
            loaded.rows(),
            loaded.added(),
            loaded.known(),
            loaded.refused(),
            loaded.bad().stream().map(row -> new BadRow(row.detail()).line(row.line())).toList()));
  }

  private static EncounterNote shown(ChargeNote note) {
    return new EncounterNote(
            EncounterNote.KindEnum.valueOf(note.kind().name()), note.place(), note.code())
        .other(note.other())
        .limit(note.limit());
  }

  private static EncounterContent checked(EncounterContent content, String at) {
    new Faults().unless(content != null, at, "Write the content of the visit.").raise();
    Faults faults =
        new Faults()
            .list(content.getDiagnoses(), at + "/diagnoses", 0, Integer.MAX_VALUE)
            .list(content.getLines(), at + "/lines", 0, Integer.MAX_VALUE);
    faults.raise();
    for (int line = 0; line < content.getLines().size(); line++) {
      ChargeLine sent = content.getLines().get(line);
      faults
          .unless(isWhole(sent.getModifiers()), at + "/lines/" + line + "/modifiers", NO_GAPS)
          .unless(isWhole(sent.getPointers()), at + "/lines/" + line + "/pointers", NO_GAPS);
    }
    faults.raise();
    return content;
  }

  private static boolean isWhole(List<?> values) {
    return values == null || values.stream().allMatch(Objects::nonNull);
  }

  private static Charges charges(EncounterContent content) {
    return new Charges(
        content.getServiceDate(),
        content.getPlaceOfService(),
        content.getDiagnoses(),
        content.getLines().stream().map(EncounterController::line).toList());
  }

  private static WantedLine line(ChargeLine line) {
    return new WantedLine(
        line.getCode(),
        line.getModifiers(),
        line.getUnits(),
        line.getChargeCents(),
        line.getPointers());
  }

  private static ResponseEntity<EncounterHead> head(
      HttpStatus status, io.claimbuoy.billing.domain.Encounter known) {
    return ResponseEntity.status(status)
        .eTag(EntityTags.of(known.version()))
        .body(
            new EncounterHead(
                known.id(),
                known.version(),
                EncounterState.valueOf(known.state().name()),
                known.state() == State.FINALIZED && known.voiding() != null));
  }

  private static EncounterRow shown(Shown one) {
    return new EncounterRow(
        one.id(),
        EncounterState.valueOf(one.state().name()),
        one.isVoidAsked(),
        one.patientId(),
        one.patientNumber(),
        one.patient().first(),
        one.patient().last(),
        one.provider().first() + " " + one.provider().last(),
        one.serviceDate(),
        one.lines(),
        one.cents());
  }

  private static Encounter shown(Encounters.Detail detail) {
    io.claimbuoy.billing.domain.Encounter known = detail.encounter();
    Charges charges = known.charges();
    List<KeptChargeLine> lines =
        IntStream.range(0, known.lines().size())
            .mapToObj(at -> shown(charges.lines().get(at), known.lines().get(at)))
            .toList();
    return new Encounter(
            known.id(),
            known.version(),
            EncounterState.valueOf(known.state().name()),
            known.practiceId(),
            known.patientId(),
            detail.patient().number(),
            detail.patient().details().name().first(),
            detail.patient().details().name().last(),
            known.providerId(),
            detail.provider().firstName() + " " + detail.provider().lastName(),
            charges.serviceDate(),
            charges.place(),
            charges.diagnoses(),
            lines,
            known.isSelfPay())
        .coverageId(known.coverageId())
        .parentId(known.parentId())
        .finalizedAt(known.finalizedAt())
        .voiding(
            known.voiding() == null
                ? null
                : new EncounterVoid(known.voiding().reason(), detail.isVoidAskedByMe()));
  }

  private static KeptChargeLine shown(WantedLine line, KeptLine kept) {
    return new KeptChargeLine(
            kept.id(),
            line.code(),
            line.modifiers(),
            line.units(),
            line.chargeCents(),
            line.pointers(),
            kept.isPriceChanged(line.chargeCents()),
            kept.authorizationLine() != null)
        .listedCents(kept.listedCents());
  }
}
