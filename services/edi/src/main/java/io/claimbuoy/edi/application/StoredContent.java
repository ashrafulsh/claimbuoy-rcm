package io.claimbuoy.edi.application;

import io.claimbuoy.platform.audit.NotAudited;
import io.claimbuoy.platform.tenancy.TenantContext;
import io.claimbuoy.platform.tenancy.TenantScope;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.transaction.support.TransactionTemplate;

@NotAudited(because = "it only reads")
final class StoredContent extends InputStream {

  private final FileStore store;
  private final TransactionTemplate transaction;
  private final UUID file;
  private final long size;
  private final String sha256;
  private final TenantScope scope = TenantContext.require();
  private final MessageDigest digest = sha256();
  private byte[] chunk = {};
  private int next;
  private int at;
  private long read;

  StoredContent(
      FileStore store, TransactionTemplate transaction, UUID file, long size, String sha256) {
    this.store = store;
    this.transaction = transaction;
    this.file = file;
    this.size = size;
    this.sha256 = sha256;
  }

  static MessageDigest sha256() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }

  @Override
  public int read() {
    byte[] one = new byte[1];
    return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
  }

  @Override
  public int read(byte[] target, int offset, int length) {
    if (length == 0) {
      return 0;
    }
    if (at == chunk.length && !load()) {
      return -1;
    }
    int count = Math.min(length, chunk.length - at);
    System.arraycopy(chunk, at, target, offset, count);
    at += count;
    return count;
  }

  private boolean load() {
    if (read == size) {
      return false;
    }
    chunk =
        TenantContext.call(scope, () -> transaction.execute(status -> store.chunk(file, next)))
            .orElseThrow(() -> new IllegalStateException("a part of the file is gone: " + file));
    next++;
    at = 0;
    read += chunk.length;
    digest.update(chunk);
    if (read >= size && !Arrays.equals(digest.digest(), HexFormat.of().parseHex(sha256))) {
      throw new IllegalStateException("the stored file is not the one that came: " + file);
    }
    return true;
  }
}
