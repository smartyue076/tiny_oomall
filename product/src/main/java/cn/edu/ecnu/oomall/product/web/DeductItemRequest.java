package cn.edu.ecnu.oomall.product.web;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/** 一种商品的库存扣减数量。 */
public record DeductItemRequest(
        @NotNull @Positive Long productId,
        @NotNull @Positive Integer quantity) {
}
