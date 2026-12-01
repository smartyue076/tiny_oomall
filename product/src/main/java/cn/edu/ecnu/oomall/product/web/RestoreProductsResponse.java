package cn.edu.ecnu.oomall.product.web;

/** 一次库存恢复请求的幂等处理结果。 */
public record RestoreProductsResponse(
        String operationId,
        String orderSn,
        boolean alreadyProcessed) {
}
