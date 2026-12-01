package cn.edu.ecnu.oomall.product.web;

import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.auth.Role;
import cn.edu.ecnu.oomall.core.auth.UserContext;
import cn.edu.ecnu.oomall.core.auth.UserToken;
import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.product.service.ProductService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api")
public class MerchantController {
    private final ProductService service;

    public MerchantController(ProductService service) {
        this.service = service;
    }

    @PostMapping("/products")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<ProductManagementView> createProduct(@Valid @RequestBody CreateProductRequest request) {
        UserToken token = requireMerchant();
        Product product = service.createProduct(token.userId(), request.name(),
                request.description(), request.price(), request.stock());
        return ApiResponse.ok(ProductManagementView.of(product));
    }

    @GetMapping("/merchant/products")
    ApiResponse<Page<ProductManagementView>> getMerchantProducts(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int pageSize) {
        UserToken token = requireMerchant();
        Page<Product> productPage = service.getMerchantProducts(token.userId(), page, pageSize);
        return ApiResponse.ok(toManagementPage(productPage));
    }

    @GetMapping("/merchant/products/{productId}")
    ApiResponse<ProductManagementView> getMerchantProduct(@PathVariable Long productId) {
        UserToken token = requireMerchant();
        Product product = service.getMerchantProduct(token.userId(), productId);
        return ApiResponse.ok(ProductManagementView.of(product));
    }

    @PutMapping("/merchant/products/{productId}")
    ApiResponse<ProductManagementView> reviseProduct(@PathVariable Long productId,
                                                      @Valid @RequestBody ReviseProductRequest request) {
        UserToken token = requireMerchant();
        Product product = service.reviseProduct(token.userId(), productId, request.name(),
                request.description(), request.price(), request.stock());
        return ApiResponse.ok(ProductManagementView.of(product));
    }

    @PutMapping("/merchant/products/{productId}/online")
    ApiResponse<ProductManagementView> putOnline(@PathVariable Long productId) {
        UserToken token = requireMerchant();
        Product product = service.putOnline(token.userId(), productId);
        return ApiResponse.ok(ProductManagementView.of(product));
    }

    @PutMapping("/merchant/products/{productId}/offline")
    ApiResponse<ProductManagementView> putOffline(@PathVariable Long productId) {
        UserToken token = requireMerchant();
        Product product = service.putOfflineByMerchant(token.userId(), productId);
        return ApiResponse.ok(ProductManagementView.of(product));
    }

    private UserToken requireMerchant() {
        UserToken token = UserContext.require();
        if (token.role() != Role.MERCHANT) {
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

    public record CreateProductRequest(@NotBlank @Size(max = 128) String name,
                                       @NotBlank @Size(max = 1000) String description,
                                       @NotNull @Min(1) Long price,
                                       @NotNull @Min(0) Integer stock) {
    }

    public record ReviseProductRequest(@NotBlank @Size(max = 128) String name,
                                       @NotBlank @Size(max = 1000) String description,
                                       @NotNull @Min(1) Long price,
                                       @NotNull @Min(0) Integer stock) {
    }
}
