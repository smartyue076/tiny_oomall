package cn.edu.ecnu.oomall.product.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

import cn.edu.ecnu.oomall.core.api.ApiResponse;


// @FeignClient：告诉 Spring，这是一个远程 HTTP Client 接口。
// url：Shop 服务地址（在appplication.yaml文件中配置）

@FeignClient(name = "shop-service", url = "${shop-service.base-url}", configuration = ShopClientConfiguration.class)
public interface ShopClient {
    @GetMapping("/api/internal/merchants/{merchantId}/shop")
    ApiResponse<ShopSnapshot> findByMerchantId(@PathVariable Long merchantId);
}
