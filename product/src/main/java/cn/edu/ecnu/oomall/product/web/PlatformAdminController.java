package cn.edu.ecnu.oomall.product.web;

import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.auth.Role;
import cn.edu.ecnu.oomall.core.auth.UserContext;
import cn.edu.ecnu.oomall.core.auth.UserToken;
import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.product.domain.ProductStatus;
import cn.edu.ecnu.oomall.product.service.ProductService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api")
public class PlatformAdminController {
    private final ProductService service;

    public PlatformAdminController(ProductService service) {
        this.service = service;
    }

    @GetMapping("/product-review-queue")
    ApiResponse<Page<ProductManagementView>> getReviewQueue(
            @RequestParam(required = false) ProductStatus status,
            @RequestParam(required = false) String name,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int pageSize) {
        requirePlatformAdmin();
        Page<Product> productPage = service.getReviewQueue(status, name, page, pageSize);
        return ApiResponse.ok(toManagementPage(productPage));
    }

    @PutMapping("/products/{productId}/review")
    ApiResponse<ProductManagementView> reviewProduct(@PathVariable Long productId,
                                                      @Valid @RequestBody ReviewProductRequest request) {
        UserToken token = requirePlatformAdmin();
        Product product = service.reviewProduct(token.userId(), productId, request.approved(), request.reason());
        return ApiResponse.ok(ProductManagementView.of(product));
    }

    @PutMapping("/products/{productId}/offline")
    ApiResponse<ProductManagementView> putOffline(@PathVariable Long productId) {
        requirePlatformAdmin();
        Product product = service.putOfflineByAdmin(productId);
        return ApiResponse.ok(ProductManagementView.of(product));
    }

    private UserToken requirePlatformAdmin() {
        UserToken token = UserContext.require();
        if (token.role() != Role.PLATFORM_ADMIN) {
            throw new IllegalStateException("unauthenticated");
        }
        return token;
    }

    private Page<ProductManagementView> toManagementPage(Page<Product> productPage) {
        List<ProductManagementView> views = new ArrayList<>();
        for (Product product : productPage.getContent()) {
            views.add(ProductManagementView.of(product));
        }
        return new PageImpl<>(views, productPage.getPageable(), productPage.getTotalElements());
    }

    public record ReviewProductRequest(boolean approved, @Size(max = 500) String reason) {
    }
}
