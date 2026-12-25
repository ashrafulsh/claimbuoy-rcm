package io.claimbuoy.billing.domain.pricing;

public record Term(
    int priority, CodeMatch codes, Method method, boolean lesserOfCharge, String reducedTogether) {}
