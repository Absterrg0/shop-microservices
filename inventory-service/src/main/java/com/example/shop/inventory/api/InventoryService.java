package com.example.shop.inventory.api;

import com.example.shop.common.web.ApiException;
import com.example.shop.inventory.api.InventoryDtos.ReservationLineRequest;
import com.example.shop.inventory.api.InventoryDtos.ReserveRequest;
import com.example.shop.inventory.domain.InventoryItem;
import com.example.shop.inventory.domain.InventoryRepository;
import com.example.shop.inventory.domain.Reservation;
import com.example.shop.inventory.domain.ReservationRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryService {

    private static final Logger log = LoggerFactory.getLogger(InventoryService.class);

    private final InventoryRepository inventory;
    private final ReservationRepository reservations;

    public InventoryService(InventoryRepository inventory, ReservationRepository reservations) {
        this.inventory = inventory;
        this.reservations = reservations;
    }

    @Transactional(readOnly = true)
    public InventoryItem getStock(Long productId) {
        return inventory.findById(productId)
                .orElseThrow(() -> ApiException.notFound("No stock record for product " + productId + "."));
    }

    @Transactional
    public InventoryItem setStock(Long productId, int available) {
        InventoryItem item = inventory.findById(productId).orElseGet(() -> new InventoryItem(productId, 0));
        item.setAvailable(available);
        return inventory.save(item);
    }

    /**
     * Holds stock for an order, all lines or none. Calling it again with the same order id returns
     * the existing reservation, so the caller can retry safely after a timeout.
     */
    @Transactional
    public Reservation reserve(ReserveRequest request) {
        Map<Long, Integer> wanted = mergeLines(request.lines());

        // Lock first, then look for an earlier reservation: a concurrent retry with the same order id
        // waits on the row locks and then sees the committed reservation.
        Map<Long, InventoryItem> items = inventory.findAllForUpdate(wanted.keySet()).stream()
                .collect(Collectors.toMap(InventoryItem::getProductId, Function.identity()));

        Optional<Reservation> existing = reservations.findById(request.orderId());
        if (existing.isPresent()) {
            if (existing.get().getStatus() == Reservation.Status.RELEASED) {
                throw ApiException.conflict("Reservation for order " + request.orderId() + " was already released.");
            }
            return existing.get();
        }

        List<String> shortages = new ArrayList<>();
        wanted.forEach((productId, quantity) -> {
            InventoryItem item = items.get(productId);
            int available = item == null ? 0 : item.getAvailable();
            if (available < quantity) {
                shortages.add("product " + productId + " (requested " + quantity + ", available " + available + ")");
            }
        });
        if (!shortages.isEmpty()) {
            throw ApiException.conflict("Insufficient stock: " + String.join(", ", shortages) + ".");
        }

        wanted.forEach((productId, quantity) -> items.get(productId).reserve(quantity));
        List<Reservation.Line> lines = wanted.entrySet().stream()
                .map(e -> new Reservation.Line(e.getKey(), e.getValue()))
                .toList();
        Reservation reservation = reservations.save(new Reservation(request.orderId(), lines));
        log.info("Reserved stock for order {}: {}", request.orderId(), wanted);
        return reservation;
    }

    /**
     * Returns held stock to the available pool. Releasing an unknown or already released order is a
     * no-op, so compensation and retries are safe.
     */
    @Transactional
    public Optional<Reservation> release(UUID orderId) {
        Optional<Reservation> found = reservations.findById(orderId);
        if (found.isEmpty() || found.get().getStatus() == Reservation.Status.RELEASED) {
            return found;
        }
        Reservation reservation = found.get();
        Map<Long, Integer> held = reservation.getLines().stream()
                .collect(Collectors.toMap(Reservation.Line::getProductId, Reservation.Line::getQuantity,
                        Integer::sum, TreeMap::new));
        inventory.findAllForUpdate(held.keySet()).forEach(item -> item.release(held.get(item.getProductId())));
        reservation.markReleased();
        log.info("Released stock for order {}", orderId);
        return Optional.of(reservation);
    }

    static Map<Long, Integer> mergeLines(List<ReservationLineRequest> lines) {
        return lines.stream().collect(Collectors.toMap(ReservationLineRequest::productId,
                ReservationLineRequest::quantity, Integer::sum, TreeMap::new));
    }
}
