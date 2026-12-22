package cn.edu.ecnu.oomall.elasticsearch;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import cn.edu.ecnu.oomall.core.api.ApiResponse;
import cn.edu.ecnu.oomall.messaging.ProductSnapshot;

@Component
public class ProductClient {
    private final RestClient client;

    public ProductClient(@Value("${product-service.base-url}") String url,
                         @Value("${internal.service-token}") String token) {
        client = SearchHttpClient.builder(url).defaultHeader("X-Internal-Service-Token", token).build();
    }

    public List<ProductSnapshot> snapshots(long after) {
        return client.get().uri("/api/internal/products/snapshots?after={after}&limit=100", after)
                .retrieve().body(new ParameterizedTypeReference<ApiResponse<List<ProductSnapshot>>>() { }).data();
    }
}
