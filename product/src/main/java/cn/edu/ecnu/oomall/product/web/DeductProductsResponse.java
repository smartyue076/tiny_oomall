package cn.edu.ecnu.oomall.product.web;

/** 一次库存扣减请求的幂等处理结果。 */
public record DeductProductsResponse(
        String operationId,
        String orderSn,
        boolean alreadyProcessed) {
}
