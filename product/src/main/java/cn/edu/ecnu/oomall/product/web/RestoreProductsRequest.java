package cn.edu.ecnu.oomall.product.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 订单服务提交的一次幂等库存恢复请求。 */
public record RestoreProductsRequest(
        @NotBlank @Size(max = 64) String operationId,
        @NotBlank @Size(max = 64) String sourceOperationId
) {
}
