package com.example.shop.inventory.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "inventory_items")
public class InventoryItem {

    @Id
    @Column(name = "product_id")
    private Long productId;

    /** Units that can still be sold. */
    @Column(nullable = false)
    private int available;

    /** Units held for placed orders. */
    @Column(nullable = false)
    private int reserved;

    @Version
    private long version;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    protected InventoryItem() {
    }

    public InventoryItem(Long productId, int available) {
        if (available < 0) {
            throw new IllegalArgumentException("available must not be negative");
        }
        this.productId = productId;
        this.available = available;
    }

    public boolean canReserve(int quantity) {
        return available >= quantity;
    }

    public void reserve(int quantity) {
        if (!canReserve(quantity)) {
            throw new IllegalStateException("Insufficient stock for product " + productId);
        }
        available -= quantity;
        reserved += quantity;
    }

    public void release(int quantity) {
        int returned = Math.min(quantity, reserved);
        reserved -= returned;
        available += returned;
    }

    public void setAvailable(int available) {
        if (available < 0) {
            throw new IllegalArgumentException("available must not be negative");
        }
        this.available = available;
    }

    @PreUpdate
    void touch() {
        updatedAt = Instant.now();
    }

    public Long getProductId() {
        return productId;
    }

    public int getAvailable() {
        return available;
    }

    public int getReserved() {
        return reserved;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
