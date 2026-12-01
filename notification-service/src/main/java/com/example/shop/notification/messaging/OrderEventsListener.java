package com.example.shop.notification.messaging;

import com.example.shop.common.event.OrderEvents;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class OrderEventsListener {

    private final NotificationService notificationService;

    public OrderEventsListener(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @KafkaListener(topics = OrderEvents.TOPIC, groupId = "${spring.kafka.consumer.group-id}")
    public void onOrderEvent(ConsumerRecord<String, String> record) {
        Header typeHeader = record.headers().lastHeader(OrderEvents.TYPE_HEADER);
        String eventType = typeHeader == null ? null : new String(typeHeader.value(), StandardCharsets.UTF_8);
        notificationService.handle(eventType, record.value());
    }
}
