package io.claimbuoy.x12;

import java.util.List;

public record ClaimFile(
    Envelope envelope, int groupControl, int setControl, Header header, List<Claim> claims) {
  public ClaimFile {
    claims = List.copyOf(claims);
  }

  public record Header(
      String batchReference,
      String submitterName,
      String contactName,
      String contactPhone,
      String receiverName) {}
}
