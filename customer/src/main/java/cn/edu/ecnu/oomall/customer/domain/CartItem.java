package cn.edu.ecnu.oomall.customer.domain;

public record CartItem(Long id, Long productId, long quantity, Long price) { }
