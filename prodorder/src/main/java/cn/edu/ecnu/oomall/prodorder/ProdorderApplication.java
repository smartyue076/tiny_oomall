package cn.edu.ecnu.oomall.prodorder;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableScheduling;

/** prodorder 服务启动入口。 */
@SpringBootApplication(scanBasePackages = "cn.edu.ecnu.oomall")
@MapperScan("cn.edu.ecnu.oomall.prodorder.repository")
@EnableFeignClients
@EnableScheduling
public class ProdorderApplication {
    public static void main(String[] args) {
        SpringApplication.run(ProdorderApplication.class, args);
    }
}
