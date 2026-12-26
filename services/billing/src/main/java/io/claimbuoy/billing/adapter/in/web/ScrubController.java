package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.EncounterState;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubFinding;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubFindingPage;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubFindingRow;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubGroup;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubGroups;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubInput;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubOverride;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubRun;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubSeverity;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubTarget;
import io.claimbuoy.billing.adapter.in.web.generated.ScrubbingApi;
import io.claimbuoy.billing.application.ScrubStore.Kept;
import io.claimbuoy.billing.application.ScrubStore.Run;
import io.claimbuoy.billing.application.ScrubStore.Shown;
import io.claimbuoy.billing.application.Scrubs;
import io.claimbuoy.platform.web.Page;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ScrubController implements ScrubbingApi {

  private final Scrubs scrubs;

  ScrubController(Scrubs scrubs) {
    this.scrubs = scrubs;
  }

  @Override
  public ResponseEntity<ScrubRun> getEncounterScrub(UUID id) {
    return ResponseEntity.ok(shown(scrubs.latest(id)));
  }

  @Override
  public ResponseEntity<ScrubRun> scrubEncounter(UUID id) {
    return ResponseEntity.ok(shown(scrubs.scrub(id)));
  }

  @Override
  public ResponseEntity<ScrubRun> getScrubRun(UUID id) {
    return ResponseEntity.ok(shown(scrubs.view(id)));
  }

  @Override
  public ResponseEntity<ScrubRun> overrideScrubFinding(UUID id, ScrubOverride why) {
    return ResponseEntity.ok(shown(scrubs.override(id, why.getReason())));
  }

  @Override
  public ResponseEntity<ScrubGroups> countScrubFindings(UUID practiceId) {
    return ResponseEntity.ok(
        new ScrubGroups(
            scrubs.groups(practiceId).stream()
                .map(
                    one ->
                        new ScrubGroup(
                            one.code(),
                            one.name(),
                            ScrubSeverity.valueOf(one.severity().name()),
                            one.count()))
                .toList()));
  }

  @Override
  public ResponseEntity<ScrubFindingPage> listScrubFindings(
      UUID practiceId, String code, Integer limit, String cursor) {
    Page<Shown> page = scrubs.page(practiceId, code, cursor, limit);
    return ResponseEntity.ok(
        new ScrubFindingPage(page.items().stream().map(ScrubController::shown).toList())
            .next(page.next()));
  }

  private static ScrubFindingRow shown(Shown one) {
    return new ScrubFindingRow(
            one.finding(),
            one.encounter(),
            one.patientId(),
            one.patient().first(),
            one.patient().last(),
            one.serviceDate(),
            EncounterState.valueOf(one.state().name()),
            ScrubSeverity.valueOf(one.severity().name()),
            one.message(),
            one.fix(),
            ScrubTarget.valueOf(one.target().name()))
        .payerName(one.payer());
  }

  private static ScrubRun shown(Run run) {
    return new ScrubRun(
        run.id(),
        run.encounter(),
        run.patient(),
        run.ruleSet(),
        run.setNumber(),
        run.isFirstPass(),
        run.isLatest(),
        run.at(),
        run.findings().stream().map(ScrubController::shown).toList());
  }

  private static ScrubFinding shown(Kept one) {
    return new ScrubFinding(
            one.id(),
            one.code(),
            one.name(),
            ScrubSeverity.valueOf(one.severity().name()),
            one.inputs().entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> new ScrubInput(entry.getKey(), String.valueOf(entry.getValue())))
                .toList(),
            one.message(),
            one.fix(),
            ScrubTarget.valueOf(one.target().name()),
            one.isOverridden())
        .lineNo(one.lineNo())
        .overrideReason(one.overrideReason());
  }
}
