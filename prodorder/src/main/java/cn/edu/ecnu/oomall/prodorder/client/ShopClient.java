package cn.edu.ecnu.oomall.prodorder.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;

import cn.edu.ecnu.oomall.core.api.ApiResponse;

@FeignClient(name = "shop-service", url = "${shop-service.base-url}")
public interface ShopClient {
    @GetMapping("/api/merchant/shop/detail")
    ApiResponse<Shop> current(@RequestHeader("X-Session-Id") String sessionId);

    record Shop(Long id) { }
}
