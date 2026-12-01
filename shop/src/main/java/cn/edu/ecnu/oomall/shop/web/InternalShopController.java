package cn.edu.ecnu.oomall.shop.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.shop.domain.Shop;
import cn.edu.ecnu.oomall.shop.service.ShopService;

/** 仅供其他业务服务读取店铺归属与经营状态的内部接口。 */
@RestController
@RequestMapping("/api/internal")
public class InternalShopController {
    private final ShopService service;
    private final String serviceToken;

    public InternalShopController(ShopService service,
                                  @Value("${internal.service-token}") String serviceToken) {
        this.service = service;
        this.serviceToken = serviceToken;
    }

    @GetMapping("/merchants/{merchantId}/shop")
    ApiResponse<ShopSnapshotView> getShopByMerchantId(@PathVariable Long merchantId,
                                                       @RequestHeader("X-Internal-Service-Token") String token) {
        requireInternalToken(token);
        Shop shop = service.getShopByMerchantId(merchantId);
        return ApiResponse.ok(ShopSnapshotView.of(shop));
    }

    private void requireInternalToken(String token) {
        byte[] expected = serviceToken.getBytes(StandardCharsets.UTF_8);
        byte[] actual = token.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expected, actual)) {
            throw new BusinessException(
                    "INTERNAL_AUTH_REQUIRED", HttpStatus.UNAUTHORIZED, "internal authentication required");
        }
    }

    public record ShopSnapshotView(Long shopId, Long merchantId, String status) {
        static ShopSnapshotView of(Shop shop) {
            return new ShopSnapshotView(shop.getId(), shop.getMerchantId(), shop.getStatus().name());
        }
    }
}
