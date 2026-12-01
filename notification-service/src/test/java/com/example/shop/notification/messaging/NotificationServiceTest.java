package com.example.shop.notification.messaging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.shop.common.event.OrderEvents;
import com.example.shop.common.event.OrderLine;
import com.example.shop.common.event.OrderPlacedEvent;
import com.example.shop.notification.domain.Notification;
import com.example.shop.notification.domain.NotificationRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

class NotificationServiceTest {

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final EmailSender emailSender = mock(EmailSender.class);
    private final NotificationService service = new NotificationService(repository, emailSender, jsonMapper);

    private final OrderPlacedEvent event = new OrderPlacedEvent(UUID.randomUUID(), UUID.randomUUID(), 1L,
            "alice@example.com", List.of(new OrderLine(1L, "KB-1", "Keyboard", 2, new BigDecimal("89.99"))),
            new BigDecimal("179.98"), Instant.now());

    @Test
    void orderPlacedSendsEmailAndRecordsNotification() {
        service.handle(OrderEvents.ORDER_PLACED, jsonMapper.writeValueAsString(event));

        verify(emailSender).send(eq("alice@example.com"), contains(event.orderId().toString()), contains("Keyboard"));
        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getEventId()).isEqualTo(event.eventId());
        assertThat(saved.getValue().isEmailed()).isTrue();
    }

    @Test
    void redeliveredEventIsSkipped() {
        when(repository.existsByEventId(event.eventId())).thenReturn(true);

        service.handle(OrderEvents.ORDER_PLACED, jsonMapper.writeValueAsString(event));

        verifyNoInteractions(emailSender);
        verify(repository, never()).save(any());
    }

    @Test
    void mailFailurePropagatesSoKafkaRetries() {
        doThrow(new MailSendException("SMTP down")).when(emailSender).send(anyString(), anyString(), anyString());

        assertThatThrownBy(() -> service.handle(OrderEvents.ORDER_PLACED, jsonMapper.writeValueAsString(event)))
                .isInstanceOf(MailSendException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void malformedPayloadFailsWithJacksonException() {
        assertThatThrownBy(() -> service.handle(OrderEvents.ORDER_PLACED, "{not json"))
                .isInstanceOf(JacksonException.class);
    }

    @Test
    void unknownEventTypeIsIgnored() {
        service.handle("SomethingNew", "{}");

        verifyNoInteractions(emailSender, repository);
    }
}
