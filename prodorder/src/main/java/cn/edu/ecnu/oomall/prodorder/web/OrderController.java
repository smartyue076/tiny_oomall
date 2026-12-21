package cn.edu.ecnu.oomall.prodorder.web;

import java.time.Instant;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.prodorder.domain.Order;
import cn.edu.ecnu.oomall.prodorder.domain.OrderStatus;
import cn.edu.ecnu.oomall.prodorder.repository.OrderRepository.Filter;
import cn.edu.ecnu.oomall.prodorder.service.OrderService;
import cn.edu.ecnu.oomall.prodorder.service.OrderService.OrderDetail;
import feign.FeignException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

@RestController
@RequestMapping("/api")
public class OrderController {
    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    ApiResponse<OrderDetail> create(@CookieValue(value = "JSESSIONID", required = false) String session,
                                   @Valid @RequestBody CreateRequest request) {
        return ApiResponse.ok(service.create(service.customer(session), request.cartItemIds(), request.addressId(),
                request.message(), request.requestId()));
    }

    @GetMapping("/orders")
    ApiResponse<Page<Order>> list(
            @CookieValue(value = "JSESSIONID", required = false) String session,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) Instant begin,
            @RequestParam(required = false) Instant end,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int pageSize) {
        return ApiResponse.ok(service.list(new Filter(service.customer(session), null, status, begin, end), page, pageSize));
    }

    @GetMapping("/orders/{id}")
    ApiResponse<OrderDetail> detail(@CookieValue(value = "JSESSIONID", required = false) String session,
                                   @PathVariable Long id) {
        return ApiResponse.ok(service.detail(service.customer(session), id));
    }

    @PutMapping("/orders/{id}/cancel")
    ApiResponse<Order> cancel(@CookieValue(value = "JSESSIONID", required = false) String session,
                               @PathVariable Long id) {
        return ApiResponse.ok(service.change(id, service.customer(session), null, OrderStatus.CANCELED));
    }

    @PutMapping("/orders/{id}/confirm-payment")
    ApiResponse<Order> confirmPayment(@CookieValue(value = "JSESSIONID", required = false) String session,
                               @PathVariable Long id) {
        return ApiResponse.ok(service.change(id, service.customer(session), null, OrderStatus.PAID));
    }

    @PutMapping("/orders/{id}/confirm")
    ApiResponse<Order> confirm(@CookieValue(value = "JSESSIONID", required = false) String session,
                               @PathVariable Long id) {
        return ApiResponse.ok(service.change(id, service.customer(session), null, OrderStatus.COMPLETED));
    }

    @GetMapping("/shops/{shopId}/orders")
    ApiResponse<Page<Order>> shopOrders(
            @RequestHeader(value = "X-Session-Id", required = false) String session,
            @PathVariable Long shopId,
            @RequestParam(required = false) OrderStatus status,
            @RequestParam(required = false) Instant begin,
            @RequestParam(required = false) Instant end,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int pageSize) {
        service.requireShop(session, shopId);
        return ApiResponse.ok(service.list(new Filter(null, shopId, status, begin, end), page, pageSize));
    }

    @PutMapping("/shops/{shopId}/orders/{id}/deliver")
    ApiResponse<Order> deliver(@RequestHeader(value = "X-Session-Id", required = false) String session,
                               @PathVariable Long shopId, @PathVariable Long id) {
        service.requireShop(session, shopId);
        return ApiResponse.ok(service.change(id, null, shopId, OrderStatus.SHIPPED));
    }

    @ExceptionHandler(FeignException.class)
    ResponseEntity<ApiResponse<Void>> dependencyError(FeignException exception) {
        int status = exception.status();
        if (status == 401 || status == 403) {
            return ResponseEntity.status(status).body(new ApiResponse<>("AUTH_REQUIRED", "access denied", null));
        }
        if (status == 400 || status == 404 || status == 409) {
            return ResponseEntity.status(status).body(new ApiResponse<>("ORDER_INVALID", "order rejected", null));
        }
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(new ApiResponse<>("DEPENDENCY_UNAVAILABLE", "service unavailable", null));
    }

    public record CreateRequest(@NotEmpty List<@NotNull @Positive Long> cartItemIds,
                                @NotNull @Positive Long addressId, @Size(max = 500) String message,
                                @NotBlank @Size(max = 64) String requestId) {
        @JsonAnySetter
        public void rejectUnknownField(String name, Object value) {
            throw new IllegalArgumentException("unexpected order field: " + name);
        }
    }
}
