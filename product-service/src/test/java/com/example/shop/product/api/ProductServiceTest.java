package com.example.shop.product.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.shop.common.web.ApiException;
import com.example.shop.product.api.ProductDtos.CreateProductRequest;
import com.example.shop.product.api.ProductDtos.UpdateProductRequest;
import com.example.shop.product.domain.Product;
import com.example.shop.product.domain.ProductRepository;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ProductServiceTest {

    private final ProductRepository repository = mock(ProductRepository.class);
    private final ProductService service = new ProductService(repository);

    @Test
    void createRejectsDuplicateSku() {
        when(repository.existsBySku("KB-1")).thenReturn(true);

        assertThatThrownBy(() -> service.create(new CreateProductRequest("KB-1", "Keyboard", null, BigDecimal.TEN)))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void getUnknownProductIsNotFound() {
        when(repository.findById(99L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.get(99L))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void updateChangesFields() {
        Product product = new Product("KB-1", "Keyboard", "old", BigDecimal.TEN);
        when(repository.findById(1L)).thenReturn(Optional.of(product));

        var updated = service.update(1L, new UpdateProductRequest("Keyboard v2", "new", new BigDecimal("12.50"), false));

        assertThat(updated.name()).isEqualTo("Keyboard v2");
        assertThat(updated.price()).isEqualByComparingTo("12.50");
        assertThat(updated.active()).isFalse();
    }

    @Test
    void batchLookupIsCapped() {
        var tooMany = LongStream.rangeClosed(1, ProductService.MAX_BATCH + 1).boxed().toList();

        assertThatThrownBy(() -> service.getByIds(tooMany))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }
}
