package io.claimbuoy.billing.adapter.in.web;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.function.Function;
import org.springframework.core.io.InputStreamResource;

final class SentFile {

  private static final long LARGEST = 200L * 1024 * 1024;

  private SentFile() {}

  static <T> T read(InputStreamResource body, Function<InputStream, T> reader) {
    try (InputStream content =
        body == null ? InputStream.nullInputStream() : body.getInputStream()) {
      try {
        return reader.apply(content);
      } finally {
        content.skip(LARGEST);
      }
    } catch (IOException broken) {
      throw new UncheckedIOException(broken);
    }
  }
}
