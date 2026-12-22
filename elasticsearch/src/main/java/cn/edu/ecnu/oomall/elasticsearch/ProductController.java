package cn.edu.ecnu.oomall.elasticsearch;

import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Page;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClientException;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.core.exception.BusinessException;
import cn.edu.ecnu.oomall.elasticsearch.RebuildService.Task;
import cn.edu.ecnu.oomall.messaging.ProductSnapshot;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

@RestController
public class ProductController {
    private final ProductIndex index;
    private final RebuildService rebuild;
    private final StringRedisTemplate redis;

    public ProductController(ProductIndex index, RebuildService rebuild, StringRedisTemplate redis) {
        this.index = index;
        this.rebuild = rebuild;
        this.redis = redis;
    }

    @GetMapping({"/products", "/api/search/products"})
    ApiResponse<Page<ProductSnapshot>> search(@RequestParam @NotBlank String name,
            @RequestParam(required = false) @Positive Long shopId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "10") @Min(1) @Max(100) int size) {
        if (((long) page + 1) * size > 10000) {
            throw new BusinessException("FIELD_INVALID", HttpStatus.BAD_REQUEST, "page exceeds search window");
        }
        try {
            return ApiResponse.ok(index.search(name.trim(), shopId, page, size));
        } catch (RestClientException exception) {
            throw new BusinessException("SEARCH_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "search unavailable");
        }
    }

    @PostMapping("/internal/products/rebuild")
    ApiResponse<Task> start(@RequestHeader(value = "X-Session-Id", required = false) String session) {
        requireAdmin(session);
        return ApiResponse.ok(rebuild.start());
    }

    @GetMapping("/internal/products/rebuild/{taskId}")
    ApiResponse<Task> get(@RequestHeader(value = "X-Session-Id", required = false) String session,
                          @PathVariable String taskId) {
        requireAdmin(session);
        return ApiResponse.ok(rebuild.get(taskId));
    }

    private void requireAdmin(String session) {
        String value;
        try {
            value = session == null || session.isBlank() ? null : redis.opsForValue().get("session:" + session);
        } catch (DataAccessException exception) {
            throw new BusinessException("DEPENDENCY_UNAVAILABLE", HttpStatus.SERVICE_UNAVAILABLE, "session unavailable");
        }
        if (value == null) {
            throw new IllegalStateException("unauthenticated");
        }
        if (!value.matches("[0-9]+:PLATFORM_ADMIN")) {
            throw new BusinessException("FORBIDDEN", HttpStatus.FORBIDDEN, "platform admin required");
        }
    }
}
