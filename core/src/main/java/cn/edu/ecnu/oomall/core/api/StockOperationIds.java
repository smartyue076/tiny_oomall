package cn.edu.ecnu.oomall.core.api;

import java.util.Optional;

/** 同一订单的扣减、取消和失败补偿共用这套编号规则。 */
public final class StockOperationIds {
    private static final String RESTORE_PREFIX = "restore-";

    private StockOperationIds() { }

    public static String deduction(String orderSn) {
        return "deduct-" + orderSn;
    }

    public static String restoration(String orderSn) {
        return RESTORE_PREFIX + orderSn;
    }

    public static Optional<String> orderSnFromRestoration(String operationId) {
        if (!operationId.startsWith(RESTORE_PREFIX)) {
            return Optional.empty();
        }
        return Optional.of(operationId.substring(RESTORE_PREFIX.length()));
    }
}
