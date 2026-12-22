package cn.edu.ecnu.oomall.elasticsearch;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

final class SearchHttpClient {
    private SearchHttpClient() { }

    // 限制重建期间的等待时间，避免依赖失联后一直阻塞增量消息。
    static RestClient.Builder builder(String url) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
        factory.setReadTimeout(Duration.ofSeconds(30));
        return RestClient.builder().baseUrl(url).requestFactory(factory);
    }
}
