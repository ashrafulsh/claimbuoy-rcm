package io.claimbuoy.edi.adapter.in.web;

import io.claimbuoy.edi.adapter.in.web.generated.AnswerEntry;
import io.claimbuoy.edi.adapter.in.web.generated.Direction;
import io.claimbuoy.edi.adapter.in.web.generated.EnvelopeEntry;
import io.claimbuoy.edi.adapter.in.web.generated.ExchangedFile;
import io.claimbuoy.edi.adapter.in.web.generated.FileDetail;
import io.claimbuoy.edi.adapter.in.web.generated.FilePage;
import io.claimbuoy.edi.adapter.in.web.generated.FileReason;
import io.claimbuoy.edi.adapter.in.web.generated.FileState;
import io.claimbuoy.edi.adapter.in.web.generated.FilesApi;
import io.claimbuoy.edi.adapter.in.web.generated.ReleaseReason;
import io.claimbuoy.edi.adapter.in.web.generated.TransactionEntry;
import io.claimbuoy.edi.application.FileStore.Contents;
import io.claimbuoy.edi.application.FileStore.Filter;
import io.claimbuoy.edi.application.Files;
import io.claimbuoy.edi.domain.RawFile;
import io.claimbuoy.platform.web.Page;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RestController;

@RestController
class FileController implements FilesApi {

  private final Files files;

  FileController(Files files) {
    this.files = files;
  }

  @Override
  public ResponseEntity<FilePage> listFiles(
      Integer limit, String cursor, Direction direction, FileState state, UUID partnerId) {
    Page<RawFile> page =
        files.page(
            new Filter(
                same(RawFile.Direction.class, direction),
                same(RawFile.State.class, state),
                partnerId),
            cursor,
            limit);
    return ResponseEntity.ok(
        new FilePage(page.items().stream().map(FileController::shown).toList()).next(page.next()));
  }

  @Override
  public ResponseEntity<ExchangedFile> uploadFile(
      UUID partnerId, String name, @Nullable InputStreamResource body) {
    try (InputStream content =
        body == null ? InputStream.nullInputStream() : body.getInputStream()) {
      return ResponseEntity.ok(shown(files.upload(partnerId, name, content)));
    } catch (IOException broken) {
      throw new UncheckedIOException(broken);
    }
  }

  @Override
  public ResponseEntity<FileDetail> getFile(UUID id) {
    ExchangedFile file = shown(files.get(id));
    Contents contents = files.contents(id);
    return ResponseEntity.ok(
        new FileDetail(
            file,
            contents.interchanges().stream()
                .map(
                    one ->
                        new EnvelopeEntry(
                            one.id(),
                            one.senderId(),
                            one.receiverId(),
                            one.controlNumber(),
                            one.day(),
                            one.accepted()))
                .toList(),
            contents.sets().stream()
                .map(
                    set ->
                        new TransactionEntry(
                            set.interchange(),
                            set.groupControl(),
                            set.control(),
                            set.type(),
                            TransactionEntry.StateEnum.valueOf(set.state()),
                            set.issues()))
                .toList(),
            contents.answers().stream()
                .map(
                    answer ->
                        new AnswerEntry(
                                AnswerEntry.KindEnum.fromValue(answer.kind()),
                                answer.matched(),
                                answer.code(),
                                answer.issues())
                            .aboutControlNumber(answer.aboutControlNumber())
                            .aboutSetControl(answer.aboutSet())
                            .aboutClaim(answer.aboutClaim()))
                .toList()));
  }

  @Override
  public ResponseEntity<InputStreamResource> readFileContent(UUID id) {
    return ResponseEntity.ok()
        .contentType(MediaType.TEXT_PLAIN)
        .header(
            HttpHeaders.CONTENT_DISPOSITION,
            ContentDisposition.attachment().filename(id + ".txt").build().toString())
        .header("X-Content-Type-Options", "nosniff")
        .header("Content-Security-Policy", "sandbox; default-src 'none'")
        .body(new InputStreamResource(files.content(id)));
  }

  @Override
  public ResponseEntity<ExchangedFile> releaseFile(UUID id, ReleaseReason because) {
    return ResponseEntity.ok(shown(files.release(id, because.getReason())));
  }

  private static ExchangedFile shown(RawFile file) {
    return new ExchangedFile(
            file.id(),
            file.partnerId(),
            file.partnerName(),
            same(Direction.class, file.direction()),
            file.name(),
            file.sha256(),
            file.size(),
            same(FileState.class, file.state()),
            file.waived().stream().sorted().map(waived -> same(FileReason.class, waived)).toList(),
            file.issueCount(),
            file.receivedAt())
        .reason(same(FileReason.class, file.reason()))
        .duplicateOf(file.duplicateOf())
        .confirmedAt(file.confirmedAt())
        .processedAt(file.processedAt());
  }

  private static <E extends Enum<E>> E same(Class<E> type, Enum<?> other) {
    return other == null ? null : Enum.valueOf(type, other.name());
  }
}
