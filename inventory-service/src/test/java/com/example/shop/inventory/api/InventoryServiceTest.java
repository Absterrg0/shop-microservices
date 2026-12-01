package com.example.shop.inventory.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.shop.common.web.ApiException;
import com.example.shop.inventory.api.InventoryDtos.ReservationLineRequest;
import com.example.shop.inventory.api.InventoryDtos.ReserveRequest;
import com.example.shop.inventory.domain.InventoryItem;
import com.example.shop.inventory.domain.InventoryRepository;
import com.example.shop.inventory.domain.Reservation;
import com.example.shop.inventory.domain.ReservationRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class InventoryServiceTest {

    private final InventoryRepository inventory = mock(InventoryRepository.class);
    private final ReservationRepository reservations = mock(ReservationRepository.class);
    private final InventoryService service = new InventoryService(inventory, reservations);

    @Test
    void reserveHoldsStockForEveryLine() {
        InventoryItem keyboard = new InventoryItem(1L, 10);
        InventoryItem mouse = new InventoryItem(2L, 5);
        when(inventory.findAllForUpdate(any())).thenReturn(List.of(keyboard, mouse));
        when(reservations.findById(any())).thenReturn(Optional.empty());
        when(reservations.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        UUID orderId = UUID.randomUUID();

        Reservation reservation = service.reserve(new ReserveRequest(orderId,
                List.of(new ReservationLineRequest(1L, 3), new ReservationLineRequest(2L, 5),
                        new ReservationLineRequest(1L, 1))));

        assertThat(reservation.getOrderId()).isEqualTo(orderId);
        assertThat(keyboard.getAvailable()).isEqualTo(6);
        assertThat(keyboard.getReserved()).isEqualTo(4);
        assertThat(mouse.getAvailable()).isZero();
        assertThat(mouse.getReserved()).isEqualTo(5);
    }

    @Test
    void reserveIsAllOrNothing() {
        InventoryItem keyboard = new InventoryItem(1L, 10);
        InventoryItem mouse = new InventoryItem(2L, 1);
        when(inventory.findAllForUpdate(any())).thenReturn(List.of(keyboard, mouse));
        when(reservations.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reserve(new ReserveRequest(UUID.randomUUID(),
                List.of(new ReservationLineRequest(1L, 2), new ReservationLineRequest(2L, 3)))))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessage()).contains("product 2");
                });
        assertThat(keyboard.getAvailable()).isEqualTo(10);
        assertThat(mouse.getAvailable()).isEqualTo(1);
        verify(reservations, never()).save(any());
    }

    @Test
    void unknownProductCountsAsOutOfStock() {
        when(inventory.findAllForUpdate(any())).thenReturn(List.of());
        when(reservations.findById(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.reserve(new ReserveRequest(UUID.randomUUID(),
                List.of(new ReservationLineRequest(404L, 1)))))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void repeatedReserveReturnsExistingReservation() {
        UUID orderId = UUID.randomUUID();
        InventoryItem keyboard = new InventoryItem(1L, 10);
        Reservation existing = new Reservation(orderId, List.of(new Reservation.Line(1L, 2)));
        when(inventory.findAllForUpdate(any())).thenReturn(List.of(keyboard));
        when(reservations.findById(orderId)).thenReturn(Optional.of(existing));

        Reservation result = service.reserve(new ReserveRequest(orderId, List.of(new ReservationLineRequest(1L, 2))));

        assertThat(result).isSameAs(existing);
        assertThat(keyboard.getAvailable()).isEqualTo(10);
        verify(reservations, never()).save(any());
    }

    @Test
    void releaseReturnsStockOnceAndIsIdempotent() {
        UUID orderId = UUID.randomUUID();
        InventoryItem keyboard = new InventoryItem(1L, 10);
        keyboard.reserve(4);
        Reservation reservation = new Reservation(orderId, List.of(new Reservation.Line(1L, 4)));
        when(reservations.findById(orderId)).thenReturn(Optional.of(reservation));
        when(inventory.findAllForUpdate(any())).thenReturn(List.of(keyboard));

        service.release(orderId);
        service.release(orderId);

        assertThat(reservation.getStatus()).isEqualTo(Reservation.Status.RELEASED);
        assertThat(keyboard.getAvailable()).isEqualTo(10);
        assertThat(keyboard.getReserved()).isZero();
    }

    @Test
    void releasingUnknownOrderIsNoOp() {
        when(reservations.findById(any())).thenReturn(Optional.empty());

        assertThat(service.release(UUID.randomUUID())).isEmpty();
        verify(inventory, never()).findAllForUpdate(any());
    }
}
