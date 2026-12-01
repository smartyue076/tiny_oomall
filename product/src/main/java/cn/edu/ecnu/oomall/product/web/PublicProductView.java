package cn.edu.ecnu.oomall.product.web;

import java.time.Instant;

import cn.edu.ecnu.oomall.product.domain.Product;

/** 面向顾客的商品公开字段。 */
public record PublicProductView(Long id, Long shopId, String name, String description,
                                Long price, Integer stock, Instant createdAt) {
    static PublicProductView of(Product product) {
        return new PublicProductView(product.getId(), product.getShopId(), product.getName(),
                product.getDescription(), product.getPrice(), product.getStock(), product.getCreatedAt());
    }
}
