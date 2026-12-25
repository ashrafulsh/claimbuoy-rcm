package io.claimbuoy.billing.adapter.in.web;

import io.claimbuoy.billing.adapter.in.web.generated.BadRow;
import io.claimbuoy.billing.adapter.in.web.generated.Code;
import io.claimbuoy.billing.adapter.in.web.generated.CodeKind;
import io.claimbuoy.billing.adapter.in.web.generated.CodeList;
import io.claimbuoy.billing.adapter.in.web.generated.CodeSet;
import io.claimbuoy.billing.adapter.in.web.generated.CodeSetPage;
import io.claimbuoy.billing.adapter.in.web.generated.CodeSetStatus;
import io.claimbuoy.billing.adapter.in.web.generated.CodeSetsApi;
import io.claimbuoy.billing.adapter.in.web.generated.NewCodeSet;
import io.claimbuoy.billing.application.CodeSetStore.Found;
import io.claimbuoy.billing.application.CodeSets;
import io.claimbuoy.billing.application.Codes;
import io.claimbuoy.platform.web.Page;
import io.claimbuoy.platform.web.Problems;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class CodeSetController implements CodeSetsApi {

  private static final long LARGEST_FILE = 200L * 1024 * 1024;

  private final CodeSets sets;
  private final Codes codes;

  CodeSetController(CodeSets sets, Codes codes) {
    this.sets = sets;
    this.codes = codes;
  }

  @Override
  public ResponseEntity<CodeSetPage> listCodeSets(Integer limit, String cursor) {
    Page<io.claimbuoy.billing.domain.CodeSet> page = sets.page(cursor, limit);
    return ResponseEntity.ok(
        new CodeSetPage(page.items().stream().map(CodeSetController::shown).toList())
            .next(page.next()));
  }

  @Override
  public ResponseEntity<CodeSet> addCodeSet(String idempotencyKey, NewCodeSet wanted) {
    return ResponseEntity.status(HttpStatus.CREATED)
        .body(
            shown(
                sets.add(
                    new CodeSets.Wanted(
                        wanted.getKind() == null ? null : kind(wanted.getKind()),
                        wanted.getName(),
                        wanted.getVersion(),
                        wanted.getFirstDay(),
                        wanted.getLastDay(),
                        wanted.getSource(),
                        Boolean.TRUE.equals(wanted.getLicenceAttested()),
                        wanted.getAttestedBy()))));
  }

  @Override
  public ResponseEntity<CodeSet> getCodeSet(UUID id) {
    return ResponseEntity.ok(shown(sets.get(id)));
  }

  @Override
  public ResponseEntity<CodeSet> loadCodeSet(UUID id, InputStreamResource body) {
    try (InputStream content =
        body == null ? InputStream.nullInputStream() : body.getInputStream()) {
      try {
        return ResponseEntity.ok(shown(sets.load(id, content)));
      } finally {
        content.skip(LARGEST_FILE);
      }
    } catch (IOException broken) {
      throw new UncheckedIOException(broken);
    }
  }

  @Override
  public ResponseEntity<CodeSet> activateCodeSet(UUID id, String idempotencyKey) {
    return ResponseEntity.ok(shown(sets.activate(id)));
  }

  @Override
  public ResponseEntity<CodeList> findCodes(CodeKind kind, String q, LocalDate on) {
    return ResponseEntity.ok(
        new CodeList(
            codes.search(kind(kind), q, on).stream().map(CodeSetController::shown).toList()));
  }

  @Override
  public ResponseEntity<Code> getCode(CodeKind kind, String code, LocalDate on) {
    return ResponseEntity.ok(
        codes
            .find(kind(kind), code, on)
            .map(CodeSetController::shown)
            .orElseThrow(Problems::notFound));
  }

  private static Code shown(Found found) {
    return new Code(found.code(), found.description());
  }

  private static CodeSet shown(io.claimbuoy.billing.domain.CodeSet set) {
    return new CodeSet(
            set.id(),
            CodeKind.valueOf(set.kind().name()),
            set.name(),
            set.version(),
            set.effective().first(),
            set.source(),
            set.attestedBy(),
            set.attestedAt(),
            CodeSetStatus.valueOf(set.status().name()),
            set.rows(),
            set.badRows().stream().map(row -> new BadRow(row.detail()).line(row.line())).toList())
        .lastDay(set.effective().last());
  }

  private static io.claimbuoy.billing.domain.CodeSet.Kind kind(CodeKind kind) {
    return io.claimbuoy.billing.domain.CodeSet.Kind.valueOf(kind.name());
  }
}
