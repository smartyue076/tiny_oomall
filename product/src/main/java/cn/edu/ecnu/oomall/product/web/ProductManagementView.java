package cn.edu.ecnu.oomall.product.web;

import java.time.Instant;

import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.product.domain.ProductStatus;

/** 面向商户和平台管理员的商品管理字段。 */
public record ProductManagementView(Long id, Long shopId, String name, String description,
                                    Long price, Integer stock, ProductStatus status,
                                    String rejectReason, Long auditorId, Instant auditTime,
                                    Instant createdAt, Instant updatedAt) {
    static ProductManagementView of(Product product) {
        return new ProductManagementView(product.getId(), product.getShopId(), product.getName(),
                product.getDescription(), product.getPrice(), product.getStock(), product.getStatus(),
                product.getRejectReason(), product.getAuditorId(), product.getAuditTime(),
                product.getCreatedAt(), product.getUpdatedAt());
    }
}
