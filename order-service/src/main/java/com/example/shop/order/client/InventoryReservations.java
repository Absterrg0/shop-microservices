package com.example.shop.order.client;

import com.example.shop.order.client.InventoryClient.Line;
import com.example.shop.order.client.InventoryClient.ReserveRequest;
import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Resilient access to inventory-service. Both operations are keyed by order id and idempotent on
 * the inventory side, so retrying them after a timeout cannot double-reserve or double-release.
 */
@Component
public class InventoryReservations {

    static final String SERVICE = "inventory-service";

    private final InventoryClient client;

    public InventoryReservations(InventoryClient client) {
        this.client = client;
    }

    @Retry(name = SERVICE, fallbackMethod = "reserveFallback")
    @CircuitBreaker(name = SERVICE)
    @Bulkhead(name = SERVICE)
    public void reserve(UUID orderId, Map<Long, Integer> quantities) {
        List<Line> lines = quantities.entrySet().stream().map(e -> new Line(e.getKey(), e.getValue())).toList();
        client.reserve(new ReserveRequest(orderId, lines));
    }

    @Retry(name = SERVICE, fallbackMethod = "releaseFallback")
    @CircuitBreaker(name = SERVICE)
    @Bulkhead(name = SERVICE)
    public void release(UUID orderId) {
        client.release(orderId);
    }

    @SuppressWarnings("unused")
    private void reserveFallback(UUID orderId, Map<Long, Integer> quantities, Throwable failure) {
        throw DownstreamErrors.translate(SERVICE, failure);
    }

    @SuppressWarnings("unused")
    private void releaseFallback(UUID orderId, Throwable failure) {
        throw DownstreamErrors.translate(SERVICE, failure);
    }
}
