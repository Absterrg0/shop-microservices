package com.example.shop.common.event;

import java.math.BigDecimal;

public record OrderLine(Long productId, String sku, String productName, int quantity, BigDecimal unitPrice) {
}
