package cn.edu.ecnu.oomall.elasticsearch;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import com.fasterxml.jackson.databind.JsonNode;

import cn.edu.ecnu.oomall.messaging.ProductSnapshot;

@Component
public class ProductIndex {
    private static final String ALIAS = "tiny-products";
    private final RestClient client;

    public ProductIndex(@Value("${search.url}") String url) {
        client = SearchHttpClient.builder(url).build();
    }

    public Page<ProductSnapshot> search(String name, Long shopId, int page, int size) {
        List<Object> filters = new ArrayList<>();
        filters.add(Map.of("term", Map.of("purchasable", true)));
        if (shopId != null) {
            filters.add(Map.of("term", Map.of("shopId", shopId)));
        }
        var match = Map.of("match_phrase", Map.of("name", name));
        var query = Map.of("bool", Map.of("must", match, "filter", filters));
        JsonNode hits = client.post().uri("/{alias}/_search", ALIAS)
                .body(Map.of("query", query, "from", page * size, "size", size, "track_total_hits", true,
                        "sort", List.of("_score", Map.of("productId", "asc"))))
                .retrieve().body(JsonNode.class).get("hits");
        List<ProductSnapshot> products = new ArrayList<>();
        for (JsonNode hit : hits.get("hits")) {
            JsonNode source = hit.get("_source");
            products.add(new ProductSnapshot(source.get("productId").asLong(), source.get("shopId").asLong(),
                    source.get("name").asText(), source.get("price").asLong(), true,
                    source.get("aggregateVersion").asLong()));
        }
        return new PageImpl<>(products, PageRequest.of(page, size), hits.at("/total/value").asLong());
    }

    public String create() {
        String index = ALIAS + "-" + UUID.randomUUID();
        client.put().uri("/{index}", index).contentType(MediaType.APPLICATION_JSON).body("""
                {
                  "settings": {"number_of_replicas": 0},
                  "mappings": {"properties": {
                    "productId": {"type": "long"},
                    "shopId": {"type": "long"},
                    "name": {"type": "text", "analyzer": "standard"},
                    "price": {"type": "long"},
                    "purchasable": {"type": "boolean"},
                    "aggregateVersion": {"type": "long"},
                    "eventId": {"type": "keyword"}
                  }}
                }
                """).retrieve().toBodilessEntity();
        return index;
    }

    public void activate(String index, long expected) {
        client.post().uri("/{index}/_refresh", index).retrieve().toBodilessEntity();
        JsonNode count = client.get().uri("/{index}/_count", index).retrieve().body(JsonNode.class);
        if (count.get("count").asLong() != expected || count.at("/_shards/failed").asInt() != 0) {
            throw new IllegalStateException("index count mismatch");
        }
        var remove = Map.of("remove", Map.of("index", ALIAS + "-*", "alias", ALIAS, "must_exist", false));
        var add = Map.of("add", Map.of("index", index, "alias", ALIAS));
        client.post().uri("/_aliases").body(Map.of("actions", List.of(remove, add)))
                .retrieve().toBodilessEntity();
    }

    public void apply(ProductSnapshot product, String eventId) {
        try {
            write(ALIAS, product, eventId);
        } catch (HttpClientErrorException.NotFound missing) {
            activate(create(), 0);
            write(ALIAS, product, eventId);
        }
    }

    // 保留下架文档和版本号，防止延迟到达的上架事件把商品重新放回搜索结果。
    public void write(String index, ProductSnapshot product, String eventId) {
        var document = Map.of("productId", product.productId(), "shopId", product.shopId(),
                "name", product.name(), "price", product.price(), "purchasable", product.purchasable(),
                "aggregateVersion", product.aggregateVersion(), "eventId", eventId);
        String script = """
                if (ctx._source.eventId == params.doc.eventId ||
                    ctx._source.aggregateVersion >= params.doc.aggregateVersion) {
                    ctx.op = 'none';
                } else {
                    ctx._source = params.doc;
                }
                """;
        client.post().uri("/{index}/_update/{id}?retry_on_conflict=5&require_alias={alias}",
                        index, product.productId(), ALIAS.equals(index))
                .body(Map.of("script", Map.of("source", script, "params", Map.of("doc", document)),
                        "upsert", document))
                .retrieve().toBodilessEntity();
    }
}
