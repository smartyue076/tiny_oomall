package cn.edu.ecnu.oomall.product.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.messaging.ProductSnapshot;
import cn.edu.ecnu.oomall.product.service.ProductService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api/internal")
public class InternalProductController {
    private final ProductService service;
    private final String serviceToken;

    public InternalProductController(
            ProductService service,
            @Value("${internal.service-token}") String serviceToken) {
        this.service = service;
        this.serviceToken = serviceToken;
    }

    @GetMapping("/products/snapshots")
    ApiResponse<List<ProductSnapshot>> snapshots(
            @RequestHeader(value = "X-Internal-Service-Token", required = false) String token,
            @RequestParam(defaultValue = "0") @Min(0) long after,
            @RequestParam(defaultValue = "100") @Min(1) @Max(500) int limit) {
        requireInternalToken(token);
        return ApiResponse.ok(service.snapshots(after, limit));
    }

    @PostMapping("/products/snapshots")
    ApiResponse<List<OrderProductSnapshot>> snapshots(
            @RequestHeader(value = "X-Internal-Service-Token", required = false) String token,
            @RequestBody @NotEmpty List<@NotNull @Positive Long> ids) {
        requireInternalToken(token);
        return ApiResponse.ok(service.getOnlineProductsByIds(ids).stream()
                .map(product -> new OrderProductSnapshot(product.getId(), product.getShopId(), product.getName(),
                        product.getPrice(), product.getStock())).toList());
    }

    public record OrderProductSnapshot(Long productId, Long shopId, String name, long price, int stock) { }

    @PostMapping("/products/deduct")
    ApiResponse<DeductProductsResponse> deduct(
            @Valid @RequestBody DeductProductsRequest request,
            @RequestHeader(
                    value = "X-Internal-Service-Token",
                    required = false) String token) {
        requireInternalToken(token);

        DeductProductsResponse response = service.deductProducts(request);
        return ApiResponse.ok(response);
    }

    @PostMapping("/products/restore")
    ApiResponse<RestoreProductsResponse> restore(
            @Valid @RequestBody RestoreProductsRequest request,
            @RequestHeader(
                    value = "X-Internal-Service-Token",
                    required = false) String token) {
        requireInternalToken(token);

        RestoreProductsResponse response = service.restoreProducts(request);
        return ApiResponse.ok(response);
    }

    private void requireInternalToken(String token) {
        if (token == null) {
            throw new BusinessException(
                    "INTERNAL_AUTH_REQUIRED",
                    HttpStatus.UNAUTHORIZED,
                    "internal authentication required");
        }

        byte[] expected = serviceToken.getBytes(StandardCharsets.UTF_8);
        byte[] actual = token.getBytes(StandardCharsets.UTF_8);

        if (!MessageDigest.isEqual(expected, actual)) {
            throw new BusinessException(
                    "INTERNAL_AUTH_REQUIRED",
                    HttpStatus.UNAUTHORIZED,
                    "internal authentication required");
        }
    }
}
