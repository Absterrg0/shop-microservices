package com.example.shop.order.outbox;

import com.example.shop.common.event.OrderEvents;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Polls the outbox table and publishes pending events to Kafka. Delivery is at-least-once: if the
 * process dies after Kafka acknowledges but before the row is marked, the event is sent again, so
 * consumers deduplicate by event id.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxRepository outbox;
    private final KafkaTemplate<String, String> kafka;
    private final TransactionTemplate transactionTemplate;
    private final int batchSize;
    private final Duration retention;

    public OutboxRelay(OutboxRepository outbox, KafkaTemplate<String, String> kafka,
            TransactionTemplate transactionTemplate, MeterRegistry meterRegistry,
            @Value("${app.outbox.batch-size:100}") int batchSize,
            @Value("${app.outbox.retention:7d}") Duration retention) {
        this.outbox = outbox;
        this.kafka = kafka;
        this.transactionTemplate = transactionTemplate;
        this.batchSize = batchSize;
        this.retention = retention;
        Gauge.builder("outbox.pending", outbox, OutboxRepository::countByPublishedAtIsNull)
                .description("Events written to the outbox but not yet published to Kafka")
                .register(meterRegistry);
    }

    @Scheduled(fixedDelayString = "${app.outbox.poll-interval-ms:500}")
    public void publishPending() {
        transactionTemplate.executeWithoutResult(status -> {
            List<OutboxEvent> batch = outbox.lockNextBatch(batchSize);
            for (OutboxEvent event : batch) {
                if (!publish(event)) {
                    // Stop at the first failure so later events for the same order are not sent ahead of it.
                    break;
                }
            }
        });
    }

    private boolean publish(OutboxEvent event) {
        ProducerRecord<String, String> record = new ProducerRecord<>(OrderEvents.TOPIC, event.getAggregateId(),
                event.getPayload());
        record.headers().add(OrderEvents.TYPE_HEADER, event.getEventType().getBytes(StandardCharsets.UTF_8));
        try {
            kafka.send(record).get(10, TimeUnit.SECONDS);
            event.markPublished(Instant.now());
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            event.markFailed("interrupted");
            return false;
        } catch (Exception e) {
            event.markFailed(e.getMessage());
            log.warn("Failed to publish outbox event {} ({}), attempt {}: {}", event.getId(), event.getEventType(),
                    event.getAttempts(), e.getMessage());
            return false;
        }
    }

    @Scheduled(cron = "${app.outbox.cleanup-cron:0 0 * * * *}")
    public void deleteOldPublishedEvents() {
        Integer deleted = transactionTemplate.execute(
                status -> outbox.deletePublishedBefore(Instant.now().minus(retention)));
        if (deleted != null && deleted > 0) {
            log.info("Deleted {} published outbox events older than {}", deleted, retention);
        }
    }
}
