package cn.edu.ecnu.oomall.product.client;

/** Product 服务持有的 Shop 内部接口契约，不依赖 Shop 的 Domain 类。 */
public record ShopSnapshot(Long shopId, Long merchantId, String status) {
}
