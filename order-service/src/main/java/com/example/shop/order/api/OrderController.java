package com.example.shop.order.api;

import com.example.shop.common.security.AuthenticatedUser;
import com.example.shop.order.api.OrderDtos.OrderPage;
import com.example.shop.order.api.OrderDtos.OrderResponse;
import com.example.shop.order.api.OrderDtos.PlaceOrderRequest;
import com.example.shop.order.api.OrderDtos.PlacedOrder;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Validated
@RequestMapping("/api/orders")
public class OrderController {

    private final OrderService orderService;

    public OrderController(OrderService orderService) {
        this.orderService = orderService;
    }

    /**
     * Places an order. Send an {@code Idempotency-Key} header to make retries safe: a repeated key
     * returns the original order (200) instead of creating a second one (201).
     */
    @PostMapping
    ResponseEntity<OrderResponse> place(@AuthenticationPrincipal Jwt jwt,
            @RequestHeader(name = "Idempotency-Key", required = false) @Size(max = 100) String idempotencyKey,
            @Valid @RequestBody PlaceOrderRequest request) {
        PlacedOrder placed = orderService.placeOrder(AuthenticatedUser.from(jwt), request, idempotencyKey);
        if (placed.replayed()) {
            return ResponseEntity.ok(placed.order());
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .location(URI.create("/api/orders/" + placed.order().id()))
                .body(placed.order());
    }

    @GetMapping
    OrderPage mine(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        PageRequest pageRequest = PageRequest.of(Math.max(page, 0), Math.clamp(size, 1, 100));
        return OrderPage.from(orderService.listMine(AuthenticatedUser.from(jwt), pageRequest));
    }

    @GetMapping("/{id}")
    OrderResponse get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return orderService.get(AuthenticatedUser.from(jwt), id);
    }

    @PostMapping("/{id}/cancel")
    OrderResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return orderService.cancel(AuthenticatedUser.from(jwt), id);
    }
}
