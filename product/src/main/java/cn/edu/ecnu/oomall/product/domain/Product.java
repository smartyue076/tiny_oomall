package cn.edu.ecnu.oomall.product.domain;

import java.time.Instant;

/** 店铺拥有的商品事实。 */
public class Product {
    private Long id;
    private Long shopId;
    private String name;
    private String description;
    private Long price;
    private Integer stock;
    private ProductStatus status;
    private String rejectReason;
    private Long auditorId;
    private Instant auditTime;
    private Instant createdAt;
    private Instant updatedAt;

    public Product() {
    }

    public Product(Long shopId, String name, String description, Long price, Integer stock) {
        this.shopId = shopId;
        this.name = name;
        this.description = description;
        this.price = price;
        this.stock = stock;
        this.status = ProductStatus.DRAFT;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getShopId() {
        return shopId;
    }

    public void setShopId(Long shopId) {
        this.shopId = shopId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public Long getPrice() {
        return price;
    }

    public void setPrice(Long price) {
        this.price = price;
    }

    public Integer getStock() {
        return stock;
    }

    public void setStock(Integer stock) {
        this.stock = stock;
    }

    public ProductStatus getStatus() {
        return status;
    }

    public void setStatus(ProductStatus status) {
        this.status = status;
    }

    public String getRejectReason() {
        return rejectReason;
    }

    public void setRejectReason(String rejectReason) {
        this.rejectReason = rejectReason;
    }

    public Long getAuditorId() {
        return auditorId;
    }

    public void setAuditorId(Long auditorId) {
        this.auditorId = auditorId;
    }

    public Instant getAuditTime() {
        return auditTime;
    }

    public void setAuditTime(Instant auditTime) {
        this.auditTime = auditTime;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public void approve(Long auditorId) {
        requireStatus(ProductStatus.DRAFT);
        this.status = ProductStatus.OFFLINE;
        this.rejectReason = null;
        this.auditorId = auditorId;
        this.auditTime = Instant.now();
    }

    public void reject(Long auditorId, String reason) {
        requireStatus(ProductStatus.DRAFT);
        this.status = ProductStatus.REJECTED;
        this.rejectReason = reason;
        this.auditorId = auditorId;
        this.auditTime = Instant.now();
    }

    public void revise(String name, String description, Long price, Integer stock) {
        if (this.status != ProductStatus.DRAFT && this.status != ProductStatus.REJECTED) {
            throw new IllegalStateException("product cannot be revised");
        }
        this.name = name;
        this.description = description;
        this.price = price;
        this.stock = stock;
        this.status = ProductStatus.DRAFT;
        this.rejectReason = null;
        this.auditorId = null;
        this.auditTime = null;
    }

    public void online() {
        requireStatus(ProductStatus.OFFLINE);
        this.status = ProductStatus.ONLINE;
    }

    public void offline() {
        requireStatus(ProductStatus.ONLINE);
        this.status = ProductStatus.OFFLINE;
    }

    private void requireStatus(ProductStatus expected) {
        if (this.status != expected) {
            throw new IllegalStateException("product status is not " + expected);
        }
    }
}
