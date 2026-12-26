package io.claimbuoy.x12;

final class Interchange {
  private final String kind;
  private final String type;
  private final String version;
  private final String control;
  private final StringBuilder transactions = new StringBuilder();
  private String usage = "T";
  private int sets;

  private Interchange(String kind, String type, String version, String control) {
    this.kind = kind;
    this.type = type;
    this.version = version;
    this.control = control;
  }

  static Interchange remittance() {
    return new Interchange("HP", "835", "005010X221A1", "000000001");
  }

  static Interchange syntaxAnswer() {
    return new Interchange("FA", "999", "005010X231A1", "000000002");
  }

  static Interchange claimAnswer() {
    return new Interchange("HN", "277", "005010X214", "000000003");
  }

  static Interchange claims() {
    return new Interchange("HC", "837", "005010X222A1", "000000004");
  }

  static Interchange eligibilityAnswer() {
    return new Interchange("HB", "271", "005010X279A1", "000000005");
  }

  static Interchange authorizationAnswer() {
    return new Interchange("HI", "278", "005010X217", "000000006");
  }

  static Interchange statusAnswer() {
    return new Interchange("HN", "277", "005010X212", "000000007");
  }

  Interchange production() {
    usage = "P";
    return this;
  }

  Interchange with(String... segments) {
    sets++;
    return with("%04d".formatted(sets), segments);
  }

  Interchange withControl(String setControl, String... segments) {
    sets++;
    return with(setControl, segments);
  }

  private Interchange with(String setControl, String... segments) {
    transactions.append("ST*%s*%s*%s~".formatted(type, setControl, version));
    for (String segment : segments) {
      transactions.append(segment).append('~');
    }
    transactions.append("SE*%d*%s~".formatted(segments.length + 2, setControl));
    return this;
  }

  String text() {
    return ("ISA*00*          *00*          *ZZ*ZZPAYER        *ZZ*ZZBILLER       "
                + "*261224*0930*^*00501*%s*0*%s*:~GS*%s*ZZPAYER*ZZBILLER*20261224*0930*1*X*%s~")
            .formatted(control, usage, kind, version)
        + transactions
        + "GE*%d*1~IEA*1*%s~".formatted(sets, control);
  }
}
