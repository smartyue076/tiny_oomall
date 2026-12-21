package cn.edu.ecnu.oomall.customer.client;

import java.util.List;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import cn.edu.ecnu.oomall.core.api.ApiResponse;

@FeignClient(name = "product-service", url = "${product-service.base-url}")
public interface ProductClient {
    @PostMapping("/api/products/briefs")
    ApiResponse<List<ProductBrief>> briefs(@RequestBody List<Long> ids);
}
