package com.example.shop.inventory.domain;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InventoryRepository extends JpaRepository<InventoryItem, Long> {

    /**
     * SELECT ... FOR UPDATE on the rows an order touches. Rows are locked in product id order so two
     * orders for the same products cannot deadlock.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from InventoryItem i where i.productId in :ids order by i.productId")
    List<InventoryItem> findAllForUpdate(@Param("ids") Collection<Long> ids);
}
