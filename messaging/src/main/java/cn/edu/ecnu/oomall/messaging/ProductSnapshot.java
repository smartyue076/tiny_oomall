package cn.edu.ecnu.oomall.messaging;

public record ProductSnapshot(long productId, long shopId, String name, long price,
                              boolean purchasable, long aggregateVersion) { }
