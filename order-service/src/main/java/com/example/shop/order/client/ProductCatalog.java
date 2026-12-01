package com.example.shop.order.client;

import com.example.shop.order.client.ProductClient.ProductSnapshot;
import io.github.resilience4j.bulkhead.annotation.Bulkhead;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import java.util.Collection;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Resilient access to product-service. Order of the Resilience4j aspects (outermost first):
 * Retry, then CircuitBreaker, then Bulkhead. Each attempt counts towards the breaker, and once the
 * breaker opens the retry stops at once because {@code CallNotPermittedException} is not retried.
 * The fallback sits on the outermost aspect so it sees the final outcome.
 */
@Component
public class ProductCatalog {

    static final String SERVICE = "product-service";

    private final ProductClient client;

    public ProductCatalog(ProductClient client) {
        this.client = client;
    }

    @Retry(name = SERVICE, fallbackMethod = "findByIdsFallback")
    @CircuitBreaker(name = SERVICE)
    @Bulkhead(name = SERVICE)
    public List<ProductSnapshot> findByIds(Collection<Long> ids) {
        return client.findByIds(List.copyOf(ids));
    }

    @SuppressWarnings("unused")
    private List<ProductSnapshot> findByIdsFallback(Collection<Long> ids, Throwable failure) {
        throw DownstreamErrors.translate(SERVICE, failure);
    }
}
