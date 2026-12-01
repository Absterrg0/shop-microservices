package com.example.shop.order.client;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;
import org.springframework.web.service.annotation.HttpExchange;

/** Declarative HTTP client for product-service. Spring generates the implementation. */
@HttpExchange("/api/products")
public interface ProductClient {

    @GetExchange("/by-ids")
    List<ProductSnapshot> findByIds(@RequestParam("ids") List<Long> ids);

    record ProductSnapshot(Long id, String sku, String name, BigDecimal price, boolean active) {
    }
}
