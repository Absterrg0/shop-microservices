package com.example.shop.inventory.api;

import com.example.shop.inventory.api.InventoryDtos.ReservationResponse;
import com.example.shop.inventory.api.InventoryDtos.ReserveRequest;
import com.example.shop.inventory.api.InventoryDtos.SetStockRequest;
import com.example.shop.inventory.api.InventoryDtos.StockResponse;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/inventory")
public class InventoryController {

    private final InventoryService inventoryService;

    public InventoryController(InventoryService inventoryService) {
        this.inventoryService = inventoryService;
    }

    @GetMapping("/{productId}")
    StockResponse stock(@PathVariable Long productId) {
        return StockResponse.from(inventoryService.getStock(productId));
    }

    @PutMapping("/{productId}")
    @PreAuthorize("hasRole('ADMIN')")
    StockResponse setStock(@PathVariable Long productId, @Valid @RequestBody SetStockRequest request) {
        return StockResponse.from(inventoryService.setStock(productId, request.available()));
    }

    /** Service-to-service only: order-service calls this with a client-credentials token. */
    @PostMapping("/reservations")
    @PreAuthorize("hasRole('SERVICE')")
    ReservationResponse reserve(@Valid @RequestBody ReserveRequest request) {
        return ReservationResponse.from(inventoryService.reserve(request));
    }

    @PostMapping("/reservations/{orderId}/release")
    @PreAuthorize("hasRole('SERVICE')")
    ResponseEntity<ReservationResponse> release(@PathVariable UUID orderId) {
        return inventoryService.release(orderId)
                .map(ReservationResponse::from)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.noContent().build());
    }
}
