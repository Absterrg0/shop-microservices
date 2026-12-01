package com.example.shop.product.api;

import com.example.shop.common.web.ApiException;
import com.example.shop.product.api.ProductDtos.CreateProductRequest;
import com.example.shop.product.api.ProductDtos.ProductResponse;
import com.example.shop.product.api.ProductDtos.UpdateProductRequest;
import com.example.shop.product.domain.Product;
import com.example.shop.product.domain.ProductRepository;
import java.util.Collection;
import java.util.List;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    static final int MAX_BATCH = 100;

    private final ProductRepository products;

    public ProductService(ProductRepository products) {
        this.products = products;
    }

    @Transactional(readOnly = true)
    public Page<ProductResponse> listActive(Pageable pageable) {
        return products.findByActiveTrue(pageable).map(ProductResponse::from);
    }

    @Transactional(readOnly = true)
    public ProductResponse get(Long id) {
        return ProductResponse.from(find(id));
    }

    /** Returns the products that exist among {@code ids}, active or not; callers check what is missing. */
    @Transactional(readOnly = true)
    public List<ProductResponse> getByIds(Collection<Long> ids) {
        if (ids.size() > MAX_BATCH) {
            throw ApiException.badRequest("At most " + MAX_BATCH + " ids per request.");
        }
        return products.findByIdIn(ids).stream().map(ProductResponse::from).toList();
    }

    @Transactional
    public ProductResponse create(CreateProductRequest request) {
        if (products.existsBySku(request.sku())) {
            throw ApiException.conflict("A product with SKU '" + request.sku() + "' already exists.");
        }
        try {
            Product saved = products.saveAndFlush(
                    new Product(request.sku(), request.name(), request.description(), request.price()));
            return ProductResponse.from(saved);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.conflict("A product with SKU '" + request.sku() + "' already exists.");
        }
    }

    @Transactional
    public ProductResponse update(Long id, UpdateProductRequest request) {
        Product product = find(id);
        product.update(request.name(), request.description(), request.price(), request.active());
        return ProductResponse.from(product);
    }

    @Transactional
    public void deactivate(Long id) {
        find(id).deactivate();
    }

    private Product find(Long id) {
        return products.findById(id).orElseThrow(() -> ApiException.notFound("Product " + id + " not found."));
    }
}
