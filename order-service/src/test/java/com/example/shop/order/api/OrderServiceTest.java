package com.example.shop.order.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.shop.common.event.OrderEvents;
import com.example.shop.common.security.AuthenticatedUser;
import com.example.shop.common.web.ApiException;
import com.example.shop.order.api.OrderDtos.ItemRequest;
import com.example.shop.order.api.OrderDtos.PlaceOrderRequest;
import com.example.shop.order.api.OrderDtos.PlacedOrder;
import com.example.shop.order.client.InventoryReservations;
import com.example.shop.order.client.ProductCatalog;
import com.example.shop.order.client.ProductClient.ProductSnapshot;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import com.example.shop.order.domain.OrderRepository;
import com.example.shop.order.domain.OrderStatus;
import com.example.shop.order.outbox.OutboxEvent;
import com.example.shop.order.outbox.OutboxRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class OrderServiceTest {

    private static final AuthenticatedUser ALICE =
            new AuthenticatedUser(1L, "alice", "alice@example.com", Set.of("USER"));
    private static final AuthenticatedUser BOB = new AuthenticatedUser(2L, "bob", "bob@example.com", Set.of("USER"));

    private final OrderRepository orders = mock(OrderRepository.class);
    private final OutboxRepository outbox = mock(OutboxRepository.class);
    private final ProductCatalog catalog = mock(ProductCatalog.class);
    private final InventoryReservations inventory = mock(InventoryReservations.class);
    private final OrderService service = new OrderService(orders, outbox, catalog, inventory,
            new TransactionTemplate(new NoOpTransactionManager()), JsonMapper.builder().build());

    @Test
    void placeOrderReservesStockSavesOrderAndWritesEvent() {
        when(catalog.findByIds(any())).thenReturn(List.of(
                new ProductSnapshot(1L, "KB-1", "Keyboard", new BigDecimal("89.99"), true),
                new ProductSnapshot(2L, "MS-1", "Mouse", new BigDecimal("10.00"), true)));
        when(orders.save(any())).thenAnswer(invocation -> invocation.getArgument(0));

        PlacedOrder placed = service.placeOrder(ALICE, new PlaceOrderRequest(List.of(
                new ItemRequest(1L, 1), new ItemRequest(2L, 2), new ItemRequest(1L, 1))), null);

        assertThat(placed.replayed()).isFalse();
        assertThat(placed.order().status()).isEqualTo("PLACED");
        assertThat(placed.order().total()).isEqualByComparingTo("199.98");
        verify(inventory).reserve(eq(placed.order().id()), eq(Map.of(1L, 2, 2L, 2)));

        ArgumentCaptor<OutboxEvent> event = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(event.capture());
        assertThat(event.getValue().getEventType()).isEqualTo(OrderEvents.ORDER_PLACED);
        assertThat(event.getValue().getAggregateId()).isEqualTo(placed.order().id().toString());
        assertThat(event.getValue().getPayload()).contains("\"customerEmail\":\"alice@example.com\"");
    }

    @Test
    void inactiveOrUnknownProductsAreRejectedBeforeReserving() {
        when(catalog.findByIds(any())).thenReturn(List.of(
                new ProductSnapshot(1L, "KB-1", "Keyboard", BigDecimal.TEN, false)));

        assertThatThrownBy(() -> service.placeOrder(ALICE, new PlaceOrderRequest(List.of(
                new ItemRequest(1L, 1), new ItemRequest(9L, 1))), null))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT));
        verify(inventory, never()).reserve(any(), anyMap());
    }

    @Test
    void failedOrderWriteReleasesTheReservation() {
        when(catalog.findByIds(any())).thenReturn(List.of(
                new ProductSnapshot(1L, "KB-1", "Keyboard", BigDecimal.TEN, true)));
        when(orders.save(any())).thenThrow(new IllegalStateException("database down"));

        assertThatThrownBy(() -> service.placeOrder(ALICE, new PlaceOrderRequest(List.of(new ItemRequest(1L, 1))),
                null)).hasMessage("database down");

        ArgumentCaptor<UUID> reserved = ArgumentCaptor.forClass(UUID.class);
        verify(inventory).reserve(reserved.capture(), anyMap());
        verify(inventory).release(reserved.getValue());
    }

    @Test
    void repeatedIdempotencyKeyReturnsOriginalOrder() {
        Order existing = Order.place(UUID.randomUUID(), 1L, "alice", "alice@example.com", "key-1",
                List.of(new OrderItem(1L, "KB-1", "Keyboard", BigDecimal.TEN, 1)));
        when(orders.findByUserIdAndIdempotencyKey(1L, "key-1")).thenReturn(Optional.of(existing));

        PlacedOrder placed = service.placeOrder(ALICE, new PlaceOrderRequest(List.of(new ItemRequest(1L, 1))), "key-1");

        assertThat(placed.replayed()).isTrue();
        assertThat(placed.order().id()).isEqualTo(existing.getId());
        verify(catalog, never()).findByIds(any());
        verify(inventory, never()).reserve(any(), anyMap());
    }

    @Test
    void cancelReleasesStockAndWritesEvent() {
        Order order = Order.place(UUID.randomUUID(), 1L, "alice", "alice@example.com", null,
                List.of(new OrderItem(1L, "KB-1", "Keyboard", BigDecimal.TEN, 1)));
        when(orders.findById(order.getId())).thenReturn(Optional.of(order));

        var response = service.cancel(ALICE, order.getId());

        assertThat(response.status()).isEqualTo("CANCELLED");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(inventory).release(order.getId());
        ArgumentCaptor<OutboxEvent> event = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(event.capture());
        assertThat(event.getValue().getEventType()).isEqualTo(OrderEvents.ORDER_CANCELLED);
    }

    @Test
    void cancelKeepsOrderWhenInventoryIsDown() {
        Order order = Order.place(UUID.randomUUID(), 1L, "alice", "alice@example.com", null,
                List.of(new OrderItem(1L, "KB-1", "Keyboard", BigDecimal.TEN, 1)));
        when(orders.findById(order.getId())).thenReturn(Optional.of(order));
        doThrow(ApiException.serviceUnavailable("inventory-service is unavailable", null))
                .when(inventory).release(order.getId());

        assertThatThrownBy(() -> service.cancel(ALICE, order.getId()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PLACED);
        verify(outbox, never()).save(any());
    }

    @Test
    void otherUsersCannotSeeAnOrder() {
        Order order = Order.place(UUID.randomUUID(), 1L, "alice", "alice@example.com", null,
                List.of(new OrderItem(1L, "KB-1", "Keyboard", BigDecimal.TEN, 1)));
        when(orders.findById(order.getId())).thenReturn(Optional.of(order));

        assertThatThrownBy(() -> service.get(BOB, order.getId()))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    /** Runs the callback without a database, so the service logic can be tested on its own. */
    private static final class NoOpTransactionManager extends AbstractPlatformTransactionManager {

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
