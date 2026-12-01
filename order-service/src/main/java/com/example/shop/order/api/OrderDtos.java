package com.example.shop.order.api;

import com.example.shop.order.domain.Order;
import com.example.shop.order.domain.OrderItem;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;

public final class OrderDtos {

    private OrderDtos() {
    }

    public record PlaceOrderRequest(@NotEmpty @Size(max = 50) List<@Valid @NotNull ItemRequest> items) {
    }

    public record ItemRequest(@NotNull Long productId, @Min(1) @Max(100) int quantity) {
    }

    public record OrderItemResponse(Long productId, String sku, String productName, BigDecimal unitPrice,
            int quantity, BigDecimal lineTotal) {

        static OrderItemResponse from(OrderItem item) {
            return new OrderItemResponse(item.getProductId(), item.getSku(), item.getProductName(),
                    item.getUnitPrice(), item.getQuantity(), item.lineTotal());
        }
    }

    public record OrderResponse(UUID id, String status, Long userId, List<OrderItemResponse> items,
            BigDecimal total, Instant createdAt, Instant updatedAt) {

        public static OrderResponse from(Order order) {
            return new OrderResponse(order.getId(), order.getStatus().name(), order.getUserId(),
                    order.getItems().stream().map(OrderItemResponse::from).toList(), order.getTotal(),
                    order.getCreatedAt(), order.getUpdatedAt());
        }
    }

    public record OrderPage(List<OrderResponse> content, int page, int size, long totalElements, int totalPages) {

        public static OrderPage from(Page<OrderResponse> page) {
            return new OrderPage(page.getContent(), page.getNumber(), page.getSize(), page.getTotalElements(),
                    page.getTotalPages());
        }
    }

    /** Result of placing an order. {@code replayed} is true when an Idempotency-Key matched an earlier order. */
    public record PlacedOrder(OrderResponse order, boolean replayed) {
    }
}
