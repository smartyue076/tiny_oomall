package cn.edu.ecnu.oomall.product;

import org.springframework.boot.SpringApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.mybatis.spring.annotation.MapperScan;

/** product 服务启动入口。 */
@SpringBootApplication(scanBasePackages = "cn.edu.ecnu.oomall")
@EnableScheduling
@MapperScan("cn.edu.ecnu.oomall.product.repository")
@EnableFeignClients(basePackages = "cn.edu.ecnu.oomall.product.client")
public class ProductApplication {
    public static void main(String[] args) {
        SpringApplication.run(ProductApplication.class, args);
    }
}
