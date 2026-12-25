package io.claimbuoy.ledger.application;

import java.util.UUID;

public record PatientAccount(
    UUID practiceId, UUID patientId, String number, String status, int version) {}
