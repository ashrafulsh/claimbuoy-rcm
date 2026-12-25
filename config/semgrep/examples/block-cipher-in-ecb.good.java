class Good {

  Cipher goodMode() throws GeneralSecurityException {
    return Cipher.getInstance("AES/GCM/NoPadding");
  }

  Cipher goodSingleBlock() throws GeneralSecurityException {
    return Cipher.getInstance("RSA/ECB/OAEPPadding");
  }
}
