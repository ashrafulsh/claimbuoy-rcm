package io.claimbuoy.edi;

import io.claimbuoy.testkit.SignedTokens;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

record SentClaims(UUID batch, UUID practice, List<UUID> submissions) {

  static final String STREET = "1 Imaginary Way";

  static SentClaims of(UUID practice, int claims) {
    return of(practice, Collections.nCopies(claims, STREET));
  }

  static SentClaims of(UUID practice, List<String> streets) {
    List<UUID> submissions = streets.stream().map(street -> UUID.randomUUID()).toList();
    return inBatch(practice, submissions, streets);
  }

  static SentClaims inBatch(UUID practice, List<UUID> submissions, List<String> streets) {
    SentClaims sent = new SentClaims(UUID.randomUUID(), practice, submissions);
    sent.publish(
        null,
        IntStream.range(0, submissions.size())
            .mapToObj(at -> claim(submissions.get(at), streets.get(at)))
            .toList(),
        null);
    return sent;
  }

  void publish(UUID after, List<Map<String, Object>> items, UUID next) {
    Map<String, Object> part = new HashMap<>();
    part.put("practiceId", practice);
    part.put("submitterName", "Quillfeather Billing (DEMO)");
    part.put("items", items);
    part.put("next", next);
    SignedTokens.LOCAL.submissions(batch, after, part);
  }

  static Map<String, Object> claim(UUID submission, String street) {
    Map<String, Object> claim = new HashMap<>();
    claim.put("submissionId", submission);
    claim.put("claimId", UUID.randomUUID());
    claim.put("seq", 1);
    claim.put("pcn", InquiryLine.traceOf(submission).substring(3));
    claim.put("frequency", "1");
    claim.put(
        "biller",
        Map.of(
            "name",
            "Quillfeather Family Practice",
            "npi",
            "9000000015",
            "taxId",
            "009999999",
            "address",
            address("2 Imaginary Way")));
    claim.put(
        "coverage",
        Map.of(
            "order",
            1,
            "relationship",
            "SELF",
            "memberId",
            InquiryLine.MEMBER,
            "filingIndicator",
            "CI",
            "payerCode",
            "ZZPAY01",
            "payerName",
            "Zorblatt Mutual (DEMO)"));
    claim.put("subscriber", person("Wobble", "1980-02-29", street));
    claim.put("placeOfService", "11");
    claim.put("diagnoses", List.of("ZZD01"));
    claim.put(
        "rendering", Map.of("lastName", "Quillfeather", "firstName", "Ada", "npi", "9000000023"));
    claim.put("totalCents", 15000);
    claim.put("lines", List.of(line("00000000-0000-4000-8000-0000000000a1", "ZZ101", 15000)));
    return claim;
  }

  static Map<String, Object> person(String first, String born, String street) {
    return Map.of(
        "firstName",
        first,
        "lastName",
        "Testerson",
        "birthDate",
        born,
        "sex",
        "U",
        "address",
        address(street));
  }

  private static Map<String, Object> address(String street) {
    return Map.of("line1", street, "city", "Demoville", "state", "ZZ", "postalCode", "00000");
  }

  static Map<String, Object> line(String id, String code, long cents) {
    return Map.of(
        "id",
        id,
        "serviceDate",
        "2026-12-01",
        "code",
        code,
        "modifiers",
        List.of(),
        "units",
        1,
        "chargeCents",
        cents,
        "pointers",
        List.of(1));
  }
}
