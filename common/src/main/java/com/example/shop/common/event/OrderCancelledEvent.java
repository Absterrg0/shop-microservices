package com.example.shop.common.event;

import java.time.Instant;
import java.util.UUID;

public record OrderCancelledEvent(
        UUID eventId,
        UUID orderId,
        Long userId,
        String customerEmail,
        String reason,
        Instant occurredAt) {
}
