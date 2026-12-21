package cn.edu.ecnu.oomall.product.web;

import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.product.domain.Product;
import cn.edu.ecnu.oomall.product.service.ProductService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api")
public class ProductController {
    private final ProductService service;

    public ProductController(ProductService service) {
        this.service = service;
    }

    @GetMapping("/products")
    @ResponseStatus(HttpStatus.OK)
    ApiResponse<Page<PublicProductView>> getOnlineProducts(
            @RequestParam(required = false) String name,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int pageSize) {
        Page<Product> productPage = service.getOnlineProducts(name, page, pageSize);
        List<PublicProductView> views = new ArrayList<>();
        for (Product product : productPage.getContent()) {
            views.add(PublicProductView.of(product));
        }
        Page<PublicProductView> viewPage = new PageImpl<>(
                views, productPage.getPageable(), productPage.getTotalElements());
        return ApiResponse.ok(viewPage);
    }

    @PostMapping("/products/briefs")
    ApiResponse<List<ProductBrief>> briefs(@RequestBody @NotEmpty List<@NotNull @Positive Long> ids) {
        List<ProductBrief> briefs = new ArrayList<>();
        for (Product product : service.getOnlineProductsByIds(ids)) {
            briefs.add(new ProductBrief(product.getId(), product.getName(), product.getPrice(),
                    product.getStock() > 0));
        }
        return ApiResponse.ok(briefs);
    }

    public record ProductBrief(Long productId, String name, Long currentPrice, boolean purchasable) { }

    @GetMapping("/products/{productId}")
    ApiResponse<PublicProductView> getOnlineProduct(@PathVariable Long productId) {
        Product product = service.getOnlineProduct(productId);
        return ApiResponse.ok(PublicProductView.of(product));
    }
}
