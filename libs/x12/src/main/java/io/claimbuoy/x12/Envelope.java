package io.claimbuoy.x12;

import java.time.LocalDateTime;

public record Envelope(
    String senderId,
    String receiverId,
    LocalDateTime createdAt,
    int controlNumber,
    boolean answerRequested) {}
