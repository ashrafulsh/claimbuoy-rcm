package io.claimbuoy.platform.crypto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FieldCipherTest {

  private static final SealedColumn TAX_ID = new SealedColumn("provider", "tax_id");
  private static final UUID ROW = UUID.fromString("0198c000-0000-7000-8000-000000000001");
  private static final UUID OTHER_ROW = UUID.fromString("0198c000-0000-7000-8000-000000000002");

  private static final Map<Integer, DataKey> KEYS = Map.of(1, key(1), 2, key(2));

  private final FieldCipher older = cipher("billing", 1);
  private final FieldCipher cipher = cipher("billing", 2);

  @ParameterizedTest
  @ValueSource(strings = {"", "00-0000001", "Zoë Ångström 李"})
  void roundTrip(String clear) {
    assertThat(cipher.open(TAX_ID, ROW, cipher.seal(TAX_ID, ROW, clear))).isEqualTo(clear);
  }

  @Test
  void theStoredFormIsFormatVersionNonceTextTag() {
    byte[] sealed = cipher.seal(TAX_ID, ROW, "00-0000001").sealed();

    ByteBuffer parts = ByteBuffer.wrap(sealed);
    assertThat(parts.get()).isEqualTo((byte) 1);
    assertThat(parts.getInt()).isEqualTo(2);
    assertThat(sealed).hasSize(1 + 4 + 12 + "00-0000001".length() + 16);
  }

  @Test
  void copiedToOtherRowDoesNotOpen() {
    SensitiveString sealed = cipher.seal(TAX_ID, ROW, "00-0000001");

    assertUnreadable(() -> cipher.open(TAX_ID, OTHER_ROW, sealed));
    assertUnreadable(() -> cipher.open(new SealedColumn("provider", "phone"), ROW, sealed));
    assertUnreadable(() -> cipher.open(new SealedColumn("payer", "tax_id"), ROW, sealed));
    assertUnreadable(() -> cipher("ledger", 2).open(TAX_ID, ROW, sealed));
  }

  @Test
  void everyChangedByteIsNoticed() {
    byte[] sealed = cipher.seal(TAX_ID, ROW, "00-0000001").sealed();
    for (int place = 0; place < sealed.length; place++) {
      byte[] changed = sealed.clone();
      changed[place] ^= 1;
      assertUnreadable(() -> cipher.open(TAX_ID, ROW, new SensitiveString(changed)));
    }
    assertUnreadable(() -> cipher.open(TAX_ID, ROW, new SensitiveString(new byte[0])));
  }

  @Test
  void nonceNeverRepeats() {
    Set<ByteBuffer> nonces = HashSet.newHashSet(1_000_000);
    for (int value = 0; value < 1_000_000; value++) {
      byte[] sealed = cipher.seal(TAX_ID, ROW, "x").sealed();
      nonces.add(ByteBuffer.wrap(sealed, 5, 12).slice());
    }

    assertThat(nonces.size()).isEqualTo(1_000_000);
  }

  @Test
  void oldVersionStillOpens() {
    SensitiveString old = older.seal(TAX_ID, ROW, "00-0000001");

    assertThat(cipher.open(TAX_ID, ROW, old)).isEqualTo("00-0000001");
    assertThat(cipher.seal(TAX_ID, ROW, "00-0000001").sealed()[4]).isEqualTo((byte) 2);
  }

  @Test
  void nothingPrintsAValueOrAKey() {
    SensitiveString sealed = cipher.seal(TAX_ID, ROW, "00-0000001");

    assertThat(sealed).hasToString("[sealed]");
    assertThat("%s %s".formatted(sealed, key(1))).isEqualTo("[sealed] [key 1]");
    assertThatThrownBy(() -> cipher.open(TAX_ID, OTHER_ROW, sealed))
        .hasNoCause()
        .hasMessageNotContainingAny("00-0000001", ROW.toString());
  }

  @Test
  void theDatabaseGetsOnlyTheSealedBytes() {
    SensitiveStringConverter converter = new SensitiveStringConverter();
    SensitiveString sealed = cipher.seal(TAX_ID, ROW, "00-0000001");

    byte[] stored = converter.convertToDatabaseColumn(sealed);

    assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("0000001");
    assertThat(converter.convertToEntityAttribute(stored)).isEqualTo(sealed);
    assertThat(converter.convertToDatabaseColumn(null)).isNull();
    assertThat(converter.convertToEntityAttribute(null)).isNull();
  }

  @Test
  void aSealedColumnHasPlainNames() {
    assertThatThrownBy(() -> new SealedColumn("provider; drop table provider", "tax_id"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void theMasterKeyOpensOnlyItsOwnPlace() {
    MasterKeyFile master = new MasterKeyFile("master_key_billing", "ab".repeat(32) + "\n");
    byte[] wrapped = master.wrap(new byte[] {1, 2, 3}, "here");

    assertThat(master.unwrap(wrapped, "here")).containsExactly(1, 2, 3);
    assertUnreadable(() -> master.unwrap(wrapped, "there"));
    assertUnreadable(() -> new MasterKeyFile("other", "cd".repeat(32)).unwrap(wrapped, "here"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "abc", "not hexadecimal"})
  void aMissingMasterKeyNamesItsFile(String content) {
    MasterKeyFile master = new MasterKeyFile("master_key_billing", content);

    assertThat(master.isThere()).isFalse();
    assertThatThrownBy(() -> master.wrap(new byte[32], "here"))
        .hasMessageContaining("master_key_billing");
  }

  private static void assertUnreadable(org.assertj.core.api.ThrowableAssert.ThrowingCallable work) {
    assertThatThrownBy(work).isInstanceOf(UnreadableValue.class);
  }

  private static FieldCipher cipher(String service, int active) {
    return new FieldCipher(service, () -> KEYS.get(active), FieldCipherTest::known);
  }

  private static DataKey known(int version) {
    if (!KEYS.containsKey(version)) {
      throw new UnreadableValue("no key");
    }
    return KEYS.get(version);
  }

  static DataKey key(int version) {
    byte[] secret = HexFormat.of().parseHex("%02x".formatted(version).repeat(32));
    return new DataKey(version, new SecretKeySpec(secret, "AES"));
  }
}
