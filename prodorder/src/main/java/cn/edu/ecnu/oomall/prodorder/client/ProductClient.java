package cn.edu.ecnu.oomall.prodorder.client;

import java.util.List;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import cn.edu.ecnu.oomall.core.api.ApiResponse;

@FeignClient(name = "product-service", url = "${product-service.base-url}")
public interface ProductClient {
    @PostMapping("/api/internal/products/snapshots")
    ApiResponse<List<Product>> snapshots(@RequestHeader("X-Internal-Service-Token") String token,
                                         @RequestBody List<Long> ids);

    @PostMapping("/api/internal/products/deduct")
    ApiResponse<StockResult> deduct(@RequestHeader("X-Internal-Service-Token") String token,
                                    @RequestBody Deduction request);

    @PostMapping("/api/internal/products/restore")
    ApiResponse<StockResult> restore(@RequestHeader("X-Internal-Service-Token") String token,
                                     @RequestBody Restoration request);

    record Product(Long productId, Long shopId, String name, long price, int stock) { }
    record Deduction(String operationId, String orderSn, List<StockItem> items) { }
    record StockItem(Long productId, int quantity) { }
    record Restoration(String operationId, String sourceOperationId) { }
    record StockResult(String operationId, String orderSn, boolean alreadyProcessed) { }
}
