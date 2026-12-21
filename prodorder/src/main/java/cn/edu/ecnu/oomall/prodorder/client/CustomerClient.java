package cn.edu.ecnu.oomall.prodorder.client;

import java.util.List;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;

import cn.edu.ecnu.oomall.core.api.ApiResponse;

@FeignClient(name = "customer-service", url = "${customer-service.base-url}")
public interface CustomerClient {
    @GetMapping("/api/auth/sessions/current")
    ApiResponse<Long> current(@RequestHeader("Cookie") String cookie);

    @GetMapping(value = "/api/internal/customers/{customerId}/addresses/{id}", headers = "X-Internal-Call=true")
    ApiResponse<Address> address(@PathVariable Long customerId, @PathVariable Long id);

    @PostMapping("/api/internal/cart/selections")
    ApiResponse<List<Selection>> selections(@RequestHeader("X-Internal-Service-Token") String token,
                                            @RequestBody SelectionRequest request);

    record SelectionRequest(Long customerId, List<Long> cartItemIds) { }
    record Selection(Long productId, int quantity) { }
    record Address(String consignee, String mobile, String address) { }
}
