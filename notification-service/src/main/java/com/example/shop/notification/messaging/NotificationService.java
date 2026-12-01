package com.example.shop.notification.messaging;

import com.example.shop.common.event.OrderCancelledEvent;
import com.example.shop.common.event.OrderEvents;
import com.example.shop.common.event.OrderLine;
import com.example.shop.common.event.OrderPlacedEvent;
import com.example.shop.notification.domain.Notification;
import com.example.shop.notification.domain.NotificationRepository;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns order events into customer notifications. Kafka delivers at least once, so every event is
 * checked against the stored event ids first; a redelivered event does nothing.
 */
@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);

    private final NotificationRepository notifications;
    private final EmailSender emailSender;
    private final JsonMapper jsonMapper;

    public NotificationService(NotificationRepository notifications, EmailSender emailSender, JsonMapper jsonMapper) {
        this.notifications = notifications;
        this.emailSender = emailSender;
        this.jsonMapper = jsonMapper;
    }

    /**
     * Handles one event. If sending the email throws, the transaction rolls back and the Kafka
     * error handler redelivers the event, so no notification is recorded without its email.
     */
    @Transactional
    public void handle(String eventType, String payload) {
        if (OrderEvents.ORDER_PLACED.equals(eventType)) {
            OrderPlacedEvent event = jsonMapper.readValue(payload, OrderPlacedEvent.class);
            String lines = event.lines().stream().map(NotificationService::describe)
                    .collect(Collectors.joining("\n"));
            notify(event.eventId(), event.orderId(), event.userId(), event.customerEmail(), OrderEvents.ORDER_PLACED,
                    "Order confirmed: " + event.orderId(),
                    "Thanks for your order!\n\n" + lines + "\n\nTotal: " + event.total() + "\n");
        } else if (OrderEvents.ORDER_CANCELLED.equals(eventType)) {
            OrderCancelledEvent event = jsonMapper.readValue(payload, OrderCancelledEvent.class);
            notify(event.eventId(), event.orderId(), event.userId(), event.customerEmail(),
                    OrderEvents.ORDER_CANCELLED, "Order cancelled: " + event.orderId(),
                    "Your order " + event.orderId() + " was cancelled.\nReason: " + event.reason() + "\n");
        } else {
            // Unknown types are skipped so producers can add new events without breaking this consumer.
            log.debug("Ignoring event of unknown type {}", eventType);
        }
    }

    private void notify(UUID eventId, UUID orderId, Long userId, String recipient, String type, String subject,
            String body) {
        if (notifications.existsByEventId(eventId)) {
            log.info("Event {} already processed, skipping", eventId);
            return;
        }
        boolean emailed = false;
        if (recipient != null && !recipient.isBlank()) {
            emailSender.send(recipient, subject, body);
            emailed = true;
        }
        notifications.save(new Notification(eventId, orderId, userId, recipient, type, subject, body, emailed));
        log.info("Sent {} notification for order {} to user {}", type, orderId, userId);
    }

    private static String describe(OrderLine line) {
        return "  %d x %s (%s) @ %s".formatted(line.quantity(), line.productName(), line.sku(), line.unitPrice());
    }
}
