package io.claimbuoy.billing.domain;

public record FeeRow(long line, String code, String modifier, String place, long cents) {}
