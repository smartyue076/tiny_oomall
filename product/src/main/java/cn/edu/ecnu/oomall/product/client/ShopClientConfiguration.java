package cn.edu.ecnu.oomall.product.client;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import feign.RequestInterceptor;

@Configuration
class ShopClientConfiguration {
    @Bean
    RequestInterceptor internalServiceTokenInterceptor(
            @Value("${internal.service-token}") String serviceToken) {
        return requestTemplate -> requestTemplate.header("X-Internal-Service-Token", serviceToken);
    }
}
