package com.example.shop.common.event;

/**
 * Kafka contract for order lifecycle events. The payload is JSON; the {@link #TYPE_HEADER}
 * header names the event type so consumers do not depend on producer class names.
 */
public final class OrderEvents {

    public static final String TOPIC = "order-events";
    public static final String TYPE_HEADER = "eventType";

    public static final String ORDER_PLACED = "OrderPlaced";
    public static final String ORDER_CANCELLED = "OrderCancelled";

    private OrderEvents() {
    }
}
