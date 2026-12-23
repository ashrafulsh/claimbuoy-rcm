package io.claimbuoy.fixture.adapter.out;

import java.security.GeneralSecurityException;
import javax.crypto.Cipher;

public final class EncryptsByItself {

  public Cipher cipher() throws GeneralSecurityException {
    return Cipher.getInstance("AES/GCM/NoPadding");
  }
}
