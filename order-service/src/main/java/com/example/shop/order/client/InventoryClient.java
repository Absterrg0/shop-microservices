package com.example.shop.order.client;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.HttpExchange;
import org.springframework.web.service.annotation.PostExchange;

/** Declarative HTTP client for inventory-service. Spring generates the implementation. */
@HttpExchange("/api/inventory/reservations")
public interface InventoryClient {

    @PostExchange
    ReservationResult reserve(@RequestBody ReserveRequest request);

    @PostExchange("/{orderId}/release")
    void release(@PathVariable UUID orderId);

    record ReserveRequest(UUID orderId, List<Line> lines) {
    }

    record Line(Long productId, int quantity) {
    }

    record ReservationResult(UUID orderId, String status) {
    }
}
