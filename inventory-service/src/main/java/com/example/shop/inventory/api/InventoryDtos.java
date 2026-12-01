package com.example.shop.inventory.api;

import com.example.shop.inventory.domain.InventoryItem;
import com.example.shop.inventory.domain.Reservation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

public final class InventoryDtos {

    private InventoryDtos() {
    }

    public record StockResponse(Long productId, int available, int reserved) {

        public static StockResponse from(InventoryItem item) {
            return new StockResponse(item.getProductId(), item.getAvailable(), item.getReserved());
        }
    }

    public record SetStockRequest(@NotNull @Min(0) @Max(1_000_000) Integer available) {
    }

    public record ReservationLineRequest(@NotNull Long productId, @Min(1) @Max(1000) int quantity) {
    }

    public record ReserveRequest(@NotNull UUID orderId,
            @NotEmpty @Size(max = 100) List<@Valid ReservationLineRequest> lines) {
    }

    public record ReservationResponse(UUID orderId, String status, List<ReservationLineRequest> lines) {

        public static ReservationResponse from(Reservation reservation) {
            return new ReservationResponse(reservation.getOrderId(), reservation.getStatus().name(),
                    reservation.getLines().stream()
                            .map(line -> new ReservationLineRequest(line.getProductId(), line.getQuantity()))
                            .toList());
        }
    }
}
