package cn.edu.ecnu.oomall.customer.client;

public record ProductBrief(Long productId, String name, Long currentPrice, boolean purchasable) { }
