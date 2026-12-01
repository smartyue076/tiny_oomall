package cn.edu.ecnu.oomall.product.web;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** 订单服务提交的一次幂等库存扣减请求。 */
public record DeductProductsRequest(
        @NotBlank @Size(max = 64) String operationId,
        @NotBlank @Size(max = 64) String orderSn,
        @NotEmpty List<@Valid DeductItemRequest> items) {
}
