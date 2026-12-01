# OpenFeign 技术笔记

## 1. 定位

OpenFeign 是 Java 的声明式 HTTP 客户端。开发者使用 Java 接口和 Spring MVC 注解描述远程 HTTP API，框架会在应用启动时创建该接口的代理对象。调用接口方法时，代理对象负责构造 HTTP 请求、发送请求、接收响应并反序列化 JSON。

它解决的问题是：让服务间的同步 HTTP 调用具有清晰的类型、统一的配置和较少的重复代码。

```text
业务代码调用 Java 接口方法
        -> Feign 代理对象
        -> HTTP 请求
        -> 远程服务 HTTP API
        -> HTTP JSON 响应
        -> Java 返回值或异常
```

OpenFeign 不是消息队列，不直接访问远程服务的数据库，也不等同于 gRPC 这类二进制 RPC。它的底层通信协议通常仍是 HTTP 和 JSON。

本文用一个贯穿示例说明：商户在 Product 服务中创建或管理商品时，Product 需要确认该商户对应的店铺 ID 和店铺状态；但店铺数据由 Shop 服务拥有。Product 因此调用 Shop 的 HTTP API，而不是查询 `shop` 数据库。

## 2. 与其他调用方式的区别

| 方案 | 代码风格 | 适用场景 |
| --- | --- | --- |
| OpenFeign | 用接口声明远程 API | Spring Cloud 中常见的同步服务调用 |
| WebClient | 显式构造请求，可使用响应式编程 | 高并发非阻塞调用、流式响应、复杂客户端控制 |
| RestTemplate | 显式构造同步请求 | 旧项目维护；新项目通常不优先选择 |
| gRPC | 接口定义语言生成客户端，二进制协议 | 强类型、高性能、跨语言内部 RPC |
| 消息队列 | 发布事件，不等待即时结果 | 异步通知、削峰、最终一致性 |

选择 OpenFeign 的前提是：调用方确实需要在当前请求中取得远程结果。若结果不需要立刻返回，应优先考虑异步消息，而不是把同步依赖链拉长。

## 3. 最小接入步骤

### 3.1 引入依赖

使用 Spring Cloud BOM 统一管理 Spring Cloud 组件版本，然后引入 Starter：

```xml
<dependency>
    <groupId>org.springframework.cloud</groupId>
    <artifactId>spring-cloud-starter-openfeign</artifactId>
</dependency>
```

Spring Boot 与 Spring Cloud 必须选择兼容的发布列。不要在同一个项目中随意为单个 Spring Cloud 组件指定版本，否则容易产生依赖冲突。

### 3.2 启用客户端扫描

在启动类或配置类上声明：

```java
@SpringBootApplication
@EnableFeignClients(basePackages = "cn.edu.ecnu.oomall.product.client")
public class ProductApplication {
}
```

`@EnableFeignClients` 触发接口扫描和代理对象注册。缺少它时，带有 `@FeignClient` 的接口不会成为 Spring Bean。

### 3.3 定义远程接口

```java
@FeignClient(name = "shop-service", url = "${shop-service.base-url}")
public interface ShopClient {
    @GetMapping("/api/internal/merchants/{merchantId}/shop")
    ApiResponse<ShopSnapshot> findByMerchantId(@PathVariable Long merchantId);
}
```

调用：

```java
ApiResponse<ShopSnapshot> response = shopClient.findByMerchantId(7L);
ShopSnapshot shop = response.data();
```

从调用者角度，`shopClient.findByMerchantId(7L)` 像本地方法；从运行时角度，它会被转换为：

```http
GET {shop-service.base-url}/api/internal/merchants/7/shop
```

## 4. 贯穿示例：Product 调用 Shop

### 场景

商户已经登录 Product 服务，并请求创建一个商品。Session 中只能可信地得到“当前是谁”，例如 `merchantId = 7`；客户端不应自己传 `shopId`，因为它可能伪造为其他商户的店铺。

因此需要以下信息流：

```text
Product 从 Session 得到 merchantId
    -> 调用 Shop 查询 merchantId 对应的店铺
    -> Shop 返回 shopId 和 status
    -> Product 校验状态后继续自身业务
```

下面按实现顺序说明每一步。

### 第一步：Shop 提供内部 HTTP API

修改 Shop 服务，增加一个只给其他服务调用的 Controller，例如：

```java
@RestController
@RequestMapping("/api/internal")
public class InternalShopController {
    private final ShopService service;

    @GetMapping("/merchants/{merchantId}/shop")
    ApiResponse<ShopSnapshotView> getShopByMerchantId(
            @PathVariable Long merchantId) {
        Shop shop = service.getShopByMerchantId(merchantId);
        return ApiResponse.ok(ShopSnapshotView.of(shop));
    }
}
```

这个接口的职责是把 Shop 的领域对象转换为适合跨服务传输的数据。它不应该把数据库表结构、Repository 或完整 Domain 对象暴露给 Product。

### 第二步：定义小型响应 DTO

Shop 的响应只包含这次调用需要的字段：

```java
public record ShopSnapshotView(Long shopId, Long merchantId, String status) {
}
```

Product 侧也定义自己的通信 DTO：

```java
public record ShopSnapshot(Long shopId, Long merchantId, String status) {
}
```

两边名称可以相同，也可以不同；关键是 JSON 字段能对应。Product 不导入 `shop.domain.Shop`，这样 Shop 增加 `contact`、`auditTime` 等内部字段时，不会影响 Product 的编译和部署。

### 第三步：Product 声明 Feign Client

在 Product 的 `client` 包创建接口：

```java
@FeignClient(name = "shop-service", url = "${shop-service.base-url}")
public interface ShopClient {
    @GetMapping("/api/internal/merchants/{merchantId}/shop")
    ApiResponse<ShopSnapshot> findByMerchantId(@PathVariable Long merchantId);
}
```

这里的路径、HTTP 方法、路径参数和响应结构必须与 Shop 的 Controller 保持一致。至此还没有发送请求，只是完成了“远程 API 的 Java 描述”。

### 第四步：让 Spring 创建代理对象

在 Product 启动类添加：

```java
@EnableFeignClients(basePackages = "cn.edu.ecnu.oomall.product.client")
```

启动时，Spring 扫描到 `ShopClient`，为它生成代理对象，并把它注册为 Bean。因此业务服务可以通过构造器注入：

```java
public ProductService(ProductRepository products, ShopClient shopClient) {
    this.products = products;
    this.shopClient = shopClient;
}
```

### 第五步：配置目标服务地址

在 Product 的 `application.yaml` 配置：

```yaml
shop-service:
  base-url: ${SHOP_SERVICE_BASE_URL:http://127.0.0.1:8082}
```

本地开发时会访问 `http://127.0.0.1:8082`；部署到 Kubernetes 后，可以用环境变量把它替换为 Shop 的服务地址。业务代码不需要因为环境不同而修改。

### 第六步：在业务层使用 Client

Product 的业务代码只调用接口：

```java
ApiResponse<ShopSnapshot> response = shopClient.findByMerchantId(merchantId);
ShopSnapshot shop = response.data();

Long shopId = shop.shopId();
String status = shop.status();
```

Feign 在这一行调用期间完成 HTTP 请求和 JSON 反序列化。业务层只处理取得的 DTO，以及后续应做的归属或状态判断。

### 第七步：请求实际如何流转

当代码执行 `shopClient.findByMerchantId(7L)` 时：

1. Feign 代理读取 `@GetMapping`，生成 `GET /api/internal/merchants/7/shop`。
2. Feign 根据 `shop-service.base-url` 拼出完整 URL。
3. HTTP 客户端向 Shop 发送请求。
4. Shop 的 `InternalShopController` 匹配路径，从数据库查询店铺。
5. Shop 返回 `ApiResponse<ShopSnapshotView>` 的 JSON。
6. Feign 将 JSON 解析为 Product 一侧的 `ApiResponse<ShopSnapshot>`。
7. `ProductService` 从 `response.data()` 取得店铺快照。

这就是“Java 接口调用看起来像本地方法，但实际经过一次 HTTP 服务调用”的完整含义。

## 5. 接口建模原则

### 5.1 Client 只依赖通信 DTO

调用方应定义或依赖稳定的请求、响应 DTO，例如：

```java
public record ShopSnapshot(Long shopId, Long merchantId, String status) {
}
```

不要直接复用远程服务的 Entity、Domain 对象或数据库映射对象。它们通常包含内部字段和行为，一旦远程服务重构，会把实现细节泄露为跨服务编译依赖。

### 5.2 返回类型必须匹配实际 JSON

如果远程接口响应为：

```json
{
  "code": "OK",
  "message": "success",
  "data": {
    "shopId": 10,
    "merchantId": 7,
    "status": "ONLINE"
  }
}
```

Feign 方法应声明为：

```java
ApiResponse<ShopSnapshot> findByMerchantId(Long merchantId);
```

而不是直接声明为 `ShopSnapshot`。Feign 的返回类型描述的是完整 HTTP 响应体，不只是其中的 `data` 字段。

### 5.3 区分外部 API 与内部 API

内部 API 可以使用 `/api/internal/**` 一类明确路径，并且只暴露给受控网络和受信任服务。内部 API 不应因为“前端不会调用”就省略认证和授权。

## 6. 认证信息与 RequestInterceptor

很多服务间调用需要自动携带服务身份、追踪 ID 或租户 ID。`RequestInterceptor` 能统一修改每个 Feign 请求：

```java
@Configuration
class ClientConfiguration {
    @Bean
    RequestInterceptor serviceTokenInterceptor(
            @Value("${internal.service-token}") String serviceToken) {
        return template ->
                template.header("X-Internal-Service-Token", serviceToken);
    }
}
```

业务代码不需要重复设置 Header：

```java
shopClient.findByMerchantId(7L);
```

请求会自动带上：

```http
X-Internal-Service-Token: <service-token>
```

生产环境中，令牌应来自密钥管理系统或部署平台的 Secret，而非提交到仓库。更高安全等级的系统还应使用 mTLS、工作负载身份和网络策略。

## 7. 地址配置与服务发现

最简单的方式是通过配置指定固定地址：

```yaml
shop-service:
  base-url: ${SHOP_SERVICE_BASE_URL:http://127.0.0.1:8082}
```

这适合本地开发、单实例部署或已经由网关处理路由的系统。

在 Kubernetes、Nacos、Eureka 等服务发现环境中，通常不直接写固定 IP。客户端依据服务名获取实例地址，并结合负载均衡组件选择目标实例。无论使用固定 URL 还是服务发现，调用方都不应硬编码远程数据库地址。

## 8. 异常、超时与重试

远程调用必然可能失败：目标服务未启动、网络中断、连接池耗尽、响应过慢、返回 4xx 或 5xx。

Feign 通常将非 2xx 响应转换为 `FeignException`。业务层应根据失败原因转换为本系统能理解的错误：

- `404`：资源不存在，通常转换为业务上的“资源不存在”。
- `401`、`403`：调用方身份或权限配置错误，应记录安全日志并谨慎向外暴露细节。
- `409`：远程资源状态冲突，可转换为本地状态冲突。
- 连接失败、读取超时、`5xx`：依赖不可用，通常返回 `503` 或触发降级策略。

超时必须显式配置。没有超时的同步调用会长期占用业务线程，故障时可能形成级联阻塞。重试也必须谨慎：只对幂等请求或具有幂等键的写请求重试，否则可能造成重复写入。

```yaml
spring:
  cloud:
    openfeign:
      client:
        config:
          default:
            connectTimeout: 1000
            readTimeout: 2000
```

具体属性名称会随 Spring Cloud 版本调整，配置前应核对当前版本的官方文档。

## 9. 可靠性与可观测性

OpenFeign 只简化客户端调用代码，不会自动消除分布式系统的风险。生产系统通常还需要：

- 传递 Trace ID，并接入链路追踪。
- 记录目标服务、请求路径、耗时、状态码和异常类型。
- 监控请求量、错误率、P95/P99 延迟和连接池状态。
- 为关键依赖设置熔断、限流、降级或隔离策略。
- 控制调用深度，避免 A 调 B、B 调 C、C 又调 D 的长同步链路。

## 10. 常见误区

| 误区 | 正确理解 |
| --- | --- |
| Feign 是本地方法调用 | 它是网络调用，延迟和失败都必须处理 |
| 可以直接复用远程 Entity | 应使用面向通信的 DTO，避免跨服务实现耦合 |
| 只要加 `@FeignClient` 就能使用 | 还需要启用 `@EnableFeignClients` 并保证配置可解析 |
| 内部接口不需要认证 | 内部接口同样可能被误暴露或被非授权服务调用 |
| 失败就无限重试 | 非幂等写请求重试可能导致重复扣款、重复创建等问题 |
| 同步调用越多越方便 | 同步依赖链会降低整体可用性，应控制边界 |

## 11. 小结

OpenFeign 的核心价值是将同步 HTTP 调用收敛为类型明确的 Java 接口。它适合服务间即时查询或校验，但必须配合 DTO 边界、认证、超时、异常转换、观测和合理的服务拆分使用。
