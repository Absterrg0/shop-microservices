package com.example.shop.common.event;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record OrderPlacedEvent(
        UUID eventId,
        UUID orderId,
        Long userId,
        String customerEmail,
        List<OrderLine> lines,
        BigDecimal total,
        Instant occurredAt) {
}
