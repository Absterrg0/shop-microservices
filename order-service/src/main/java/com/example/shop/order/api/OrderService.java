package com.example.shop.order.api;

import com.example.shop.common.event.OrderCancelledEvent;
import com.example.shop.common.event.OrderEvents;
import com.example.shop.common.event.OrderLine;
import com.example.shop.common.event.OrderPlacedEvent;
import com.example.shop.common.security.AuthenticatedUser;
import com.example.shop.common.web.ApiException;
import com.example.shop.order.api.OrderDtos.ItemRequest;
import com.example.shop.order.api.OrderDtos.OrderResponse;
import com.example.shop.order.api.OrderDtos.PlaceOrderRequest;
import com.example.shop.order.api.OrderDtos.PlacedOrder;
import com.example.shop.order.client.InventoryReservations;
import com.example.shop.order.client.ProductCatalog;
import com.example.shop.order.client.ProductClient.ProductSnapshot;
import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import com.example.shop.order.domain.OrderRepository;
import com.example.shop.order.outbox.OutboxEvent;
import com.example.shop.order.outbox.OutboxRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Places and cancels orders.
 *
 * <p>Placing an order is a small saga across three services:
 * <ol>
 *   <li>Read current prices from product-service.</li>
 *   <li>Reserve stock in inventory-service, keyed by the new order id.</li>
 *   <li>In one local transaction, save the order and an OrderPlaced event in the outbox.</li>
 * </ol>
 * If step 3 fails, the reservation from step 2 is released (compensation). Remote calls happen
 * outside the database transaction so a slow dependency never holds a connection open.
 */
@Service
public class OrderService {

    private static final Logger log = LoggerFactory.getLogger(OrderService.class);

    private final OrderRepository orders;
    private final OutboxRepository outbox;
    private final ProductCatalog catalog;
    private final InventoryReservations inventory;
    private final TransactionTemplate transactionTemplate;
    private final JsonMapper jsonMapper;

    public OrderService(OrderRepository orders, OutboxRepository outbox, ProductCatalog catalog,
            InventoryReservations inventory, TransactionTemplate transactionTemplate, JsonMapper jsonMapper) {
        this.orders = orders;
        this.outbox = outbox;
        this.catalog = catalog;
        this.inventory = inventory;
        this.transactionTemplate = transactionTemplate;
        this.jsonMapper = jsonMapper;
    }

    public PlacedOrder placeOrder(AuthenticatedUser user, PlaceOrderRequest request, String idempotencyKey) {
        requireEndUser(user);
        if (idempotencyKey != null) {
            Optional<Order> previous = orders.findByUserIdAndIdempotencyKey(user.id(), idempotencyKey);
            if (previous.isPresent()) {
                return new PlacedOrder(OrderResponse.from(previous.get()), true);
            }
        }

        Map<Long, Integer> quantities = mergeQuantities(request.items());
        List<OrderItem> items = priceItems(quantities);

        UUID orderId = UUID.randomUUID();
        inventory.reserve(orderId, quantities);

        try {
            Order saved = transactionTemplate.execute(status -> {
                Order order = orders.save(Order.place(orderId, user.id(), user.username(), user.email(),
                        idempotencyKey, items));
                outbox.save(orderPlacedEvent(order));
                return order;
            });
            log.info("Order {} placed by user {} for {}", orderId, user.id(), saved.getTotal());
            return new PlacedOrder(OrderResponse.from(saved), false);
        } catch (DataIntegrityViolationException duplicate) {
            // A concurrent request with the same Idempotency-Key won the race; return its order.
            releaseQuietly(orderId);
            if (idempotencyKey == null) {
                throw duplicate;
            }
            return orders.findByUserIdAndIdempotencyKey(user.id(), idempotencyKey)
                    .map(order -> new PlacedOrder(OrderResponse.from(order), true))
                    .orElseThrow(() -> duplicate);
        } catch (RuntimeException e) {
            releaseQuietly(orderId);
            throw e;
        }
    }

    public OrderResponse cancel(AuthenticatedUser user, UUID orderId) {
        Order order = loadVisibleOrder(user, orderId);
        if (!order.isCancellable()) {
            return OrderResponse.from(order);
        }
        // Release first: if inventory is down the order stays PLACED and the client can retry.
        inventory.release(orderId);
        try {
            return transactionTemplate.execute(status -> {
                Order current = orders.findById(orderId).orElseThrow();
                if (current.isCancellable()) {
                    current.cancel();
                    outbox.save(orderCancelledEvent(current, user.isAdmin() && !current.isOwnedBy(user.id())
                            ? "Cancelled by an administrator" : "Cancelled by the customer"));
                }
                return OrderResponse.from(current);
            });
        } catch (OptimisticLockingFailureException concurrentCancel) {
            return OrderResponse.from(orders.findById(orderId).orElseThrow());
        }
    }

    public OrderResponse get(AuthenticatedUser user, UUID orderId) {
        return OrderResponse.from(loadVisibleOrder(user, orderId));
    }

    public Page<OrderResponse> listMine(AuthenticatedUser user, Pageable pageable) {
        requireEndUser(user);
        return orders.findByUserIdOrderByCreatedAtDesc(user.id(), pageable).map(OrderResponse::from);
    }

    private List<OrderItem> priceItems(Map<Long, Integer> quantities) {
        Map<Long, ProductSnapshot> products = catalog.findByIds(quantities.keySet()).stream()
                .collect(Collectors.toMap(ProductSnapshot::id, Function.identity()));
        List<Long> unavailable = quantities.keySet().stream()
                .filter(id -> !products.containsKey(id) || !products.get(id).active())
                .toList();
        if (!unavailable.isEmpty()) {
            throw ApiException.unprocessable("Products not available for sale: " + unavailable + ".");
        }
        return quantities.entrySet().stream()
                .map(e -> {
                    ProductSnapshot product = products.get(e.getKey());
                    return new OrderItem(product.id(), product.sku(), product.name(), product.price(), e.getValue());
                })
                .toList();
    }

    /** Owners see their orders, admins see all. Others get 404 so order ids cannot be probed. */
    private Order loadVisibleOrder(AuthenticatedUser user, UUID orderId) {
        return orders.findById(orderId)
                .filter(order -> user.isAdmin() || order.isOwnedBy(user.id()))
                .orElseThrow(() -> ApiException.notFound("Order " + orderId + " not found."));
    }

    private void releaseQuietly(UUID orderId) {
        try {
            inventory.release(orderId);
        } catch (RuntimeException e) {
            log.error("Compensation failed: stock for order {} is still reserved and must be released manually.",
                    orderId, e);
        }
    }

    private OutboxEvent orderPlacedEvent(Order order) {
        List<OrderLine> lines = order.getItems().stream()
                .map(i -> new OrderLine(i.getProductId(), i.getSku(), i.getProductName(), i.getQuantity(),
                        i.getUnitPrice()))
                .toList();
        OrderPlacedEvent event = new OrderPlacedEvent(UUID.randomUUID(), order.getId(), order.getUserId(),
                order.getCustomerEmail(), lines, order.getTotal(), Instant.now());
        return new OutboxEvent(order.getId().toString(), OrderEvents.ORDER_PLACED, jsonMapper.writeValueAsString(event));
    }

    private OutboxEvent orderCancelledEvent(Order order, String reason) {
        OrderCancelledEvent event = new OrderCancelledEvent(UUID.randomUUID(), order.getId(), order.getUserId(),
                order.getCustomerEmail(), reason, Instant.now());
        return new OutboxEvent(order.getId().toString(), OrderEvents.ORDER_CANCELLED,
                jsonMapper.writeValueAsString(event));
    }

    private static void requireEndUser(AuthenticatedUser user) {
        if (user.id() == null) {
            throw ApiException.forbidden("Only end users can place or list orders.");
        }
    }

    static Map<Long, Integer> mergeQuantities(List<ItemRequest> items) {
        Map<Long, Integer> merged = items.stream().collect(
                Collectors.toMap(ItemRequest::productId, ItemRequest::quantity, Integer::sum, TreeMap::new));
        merged.forEach((productId, quantity) -> {
            if (quantity > 100) {
                throw ApiException.badRequest("At most 100 units of product " + productId + " per order.");
            }
        });
        return merged;
    }
}
