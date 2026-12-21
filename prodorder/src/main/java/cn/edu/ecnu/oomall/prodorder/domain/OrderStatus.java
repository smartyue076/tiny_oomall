package cn.edu.ecnu.oomall.prodorder.domain;

public enum OrderStatus {
    PENDING_PAYMENT, PAID, CANCELED, SHIPPED, COMPLETED;

    public boolean canChangeTo(OrderStatus next) {
        return switch (this) {
            case PENDING_PAYMENT -> next == PAID || next == CANCELED;
            case PAID -> next == SHIPPED;
            case SHIPPED -> next == COMPLETED;
            default -> false;
        };
    }
}
