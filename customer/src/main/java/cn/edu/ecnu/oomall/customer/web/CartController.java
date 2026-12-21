package cn.edu.ecnu.oomall.customer.web;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.customer.service.CartService;
import cn.edu.ecnu.oomall.customer.service.CartService.CartSelection;
import cn.edu.ecnu.oomall.customer.service.CartService.CartView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

@RestController
@RequestMapping("/api")
public class CartController {
    private final CartService service;
    private final String serviceToken;

    public CartController(CartService service, @Value("${internal.service-token}") String serviceToken) {
        this.service = service;
        this.serviceToken = serviceToken;
    }

    @GetMapping("/cart/items")
    ApiResponse<List<CartView>> list(@AuthenticationPrincipal Long customerId) {
        return ApiResponse.ok(service.list(customerId));
    }

    @PostMapping("/cart/items")
    ResponseEntity<ApiResponse<CartView>> add(@AuthenticationPrincipal Long customerId,
                                               @Valid @RequestBody AddRequest request) {
        CartView item = service.add(customerId, request.productId(), request.quantity());
        HttpStatus status = item.quantity() == request.quantity() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(ApiResponse.ok(item));
    }

    @PutMapping("/cart/items/{productId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(@AuthenticationPrincipal Long customerId, @PathVariable @Positive Long productId,
                @Valid @RequestBody QuantityRequest request) {
        service.update(customerId, productId, request.quantity());
    }

    @DeleteMapping("/cart/items/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal Long customerId, @PathVariable @Positive Long id) {
        service.delete(customerId, id);
    }

    @PostMapping("/internal/cart/selections")
    ApiResponse<List<CartSelection>> selections(
            @RequestHeader(value = "X-Internal-Service-Token", required = false) String token,
            @Valid @RequestBody SelectionRequest request) {
        if (token == null || token.isBlank() || !MessageDigest.isEqual(serviceToken.getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8))) {
            throw new BusinessException("INTERNAL_AUTH_REQUIRED", HttpStatus.UNAUTHORIZED,
                    "internal authentication required");
        }
        return ApiResponse.ok(service.selections(request.customerId(), request.cartItemIds()));
    }

    public record AddRequest(@NotNull @Positive Long productId, @Positive int quantity) { }
    public record QuantityRequest(@Positive int quantity) { }
    public record SelectionRequest(@NotNull @Positive Long customerId,
                                   @NotEmpty List<@NotNull @Positive Long> cartItemIds) { }
}
