package io.claimbuoy.testkit;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.util.Base64;
import java.util.Map;

public final class ServiceKeys {

  public static final ServiceKeys LOCAL = new ServiceKeys();

  private final Map<String, KeyPair> readers = Map.of("ledger", pair(), "insight", pair());

  private ServiceKeys() {}

  public PrivateKey privateKeyOf(String reader) {
    return readers.get(reader).getPrivate();
  }

  Map<String, String> settingsFor(String application) {
    return Map.of(
        "master_key_" + application,
        "5a".repeat(32),
        "transit_public_key_ledger",
        text(readers.get("ledger").getPublic().getEncoded()),
        "transit_public_key_insight",
        text(readers.get("insight").getPublic().getEncoded()),
        "transit_private_key_ledger",
        text(readers.get("ledger").getPrivate().getEncoded()),
        "transit_private_key_insight",
        text(readers.get("insight").getPrivate().getEncoded()),
        "keycloak_" + application + "_client",
        "unused");
  }

  private static String text(byte[] key) {
    return Base64.getEncoder().encodeToString(key);
  }

  private static KeyPair pair() {
    try {
      KeyPairGenerator pairs = KeyPairGenerator.getInstance("RSA");
      pairs.initialize(3072);
      return pairs.generateKeyPair();
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
