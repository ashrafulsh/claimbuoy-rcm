class Bad {

  Cipher badMode() throws GeneralSecurityException {
    return Cipher.getInstance("AES/ECB/PKCS5Padding");
  }

  Cipher badModeOfAProvider(Provider provider) throws GeneralSecurityException {
    return Cipher.getInstance("DESede/ecb/NoPadding", provider);
  }

  Cipher badDefaultMode() throws GeneralSecurityException {
    return Cipher.getInstance("AES");
  }

  Cipher badOldPadding() throws GeneralSecurityException {
    return Cipher.getInstance("RSA/ECB/PKCS1Padding");
  }
}
