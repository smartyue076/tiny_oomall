package cn.edu.ecnu.oomall.prodorder.domain;

public record OrderItem(Long productId, String productName, long price, int quantity) {
    public long subtotal() {
        return Math.multiplyExact(price, quantity);
    }
}
