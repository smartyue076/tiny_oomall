# OpenFeign：微服务间的数据访问方法

在微服务架构下，各个服务分别管理自己的数据。通常一个服务只访问自己的数据库。但是在业务上，有很多场景需要读取其他服务的数据。

比如在商城系统中，商户创建商品的逻辑写在 `product` 服务里。我们从登录信息里拿到了商户 ID，可要把商品存下来，还得知道它属于哪家店铺、这家店铺现在是否营业。这些信息都在 `shop` 服务里。

那么要如何实现这个操作呢？比较容易想到的方法是把这个数据请求包装成客户端对微服务发送的请求，然后接收服务端返回的数据，这样就能得到其他服务的数据了。实际上也确实是这么做的，但有不同的实现方法与工具，接下来我们看看如何根据业务需要来进行方法选型。

## 方法选型

首先，我们要明确这个数据访问是需要同步还是异步。同步调用要等待它返回结果再往下执行，异步调用则可以先去处理其他的事情。如果是异步的场景，可以使用消息队列处理，例如 Kafka、RocketMQ 等。用消息队列也可以一定程度上平滑系统的负载。在这里我们先不讨论异步的场景，只讨论同步的情况。

在同步的场景下，使用 `HttpClient`、`RestTemplate` 这些工具，需要在调用代码中处理 URL、请求参数、请求头、返回类型等 HTTP 通信细节，写起来比较繁琐。如果使用 gRPC，通常需要自己编写 `.proto` 接口定义文件，配置 Protobuf 代码生成工具，还要让 `shop` 提供对应的 gRPC 接口，接入成本比较高。

那么有没有方便的开箱即用的方法呢？这就讲到本文用到的 OpenFeign 框架了。

它是一个声明式的 HTTP 客户端。拿上面的例子来说，我想根据商户 ID 查一下店铺信息，只需要在 Java 接口里声明一下请求发到哪里、传什么参数、返回什么类型的数据。至于这个请求具体怎么发，返回的数据怎么转成 Java 对象，OpenFeign 就帮我们做了。这样在业务代码里直接调用这个接口的方法就可以了。

当然，OpenFeign 不只能做服务间的数据访问，其本质是个 HTTP 客户端，还能用来调用第三方提供的 HTTP 接口。比如，应用 A 需要把一组数据交给系统 B 处理，再拿到处理结果，就可以用 OpenFeign 调用系统 B 提供的 HTTP 接口。

## 实现流程

使用 OpenFeign 执行跨服务访问，我们以创建商品时访问店铺信息的场景为例，主要流程如下。

1. `product` 微服务在 `ShopClient` 中声明自己需要调用什么接口；
2. `product` 调用 `ShopClient` 的方法，OpenFeign 将 HTTP 请求发送给 `shop` 提供的对应接口；
3. `shop` 去访问数据并把查询结果返回给 `product`；
4. `product` 通过 OpenFeign 解析返回的数据，校验店铺归属和营业状态，再创建商品并保存。

```text
  商户请求创建商品
             ↓
┌─────────────────────────────────────┐              ┌─────────────────────────────────────┐
│ product                             │              │ shop                                │
│ MerchantController (createProduct)  │              │                                     │
│            ↓                        │              │                                     │
│ ProductService (createProduct)      │              │                                     │
│            ↓                        │              │                                     │
│ ① ShopClient                        │ ② OpenFeign  │ InternalShopController              │
│   (findByMerchantId)                │-- HTTP GET ->│ (getShopByMerchantId)               │
│                                     │              │            ↓                        │
│                                     │              │ ShopService (getShopByMerchantId)   │
│                                     │              │            ↓                        │
│                                     │              │ ③ ShopRepository (findByMerchantId) │
│                                     │              │            ↓                        │
│ ④ ProductService                    │<--- JSON ----│ InternalShopController              │
│   (findMerchantShop)                │              │                                     │
└─────────────────────────────────────┘              └─────────────────────────────────────┘
```

OpenFeign 在中间自动完成了以下转换。

```text
Java 方法调用 → HTTP 请求 → 远程服务处理 → JSON 响应 → Java 对象
```

### 主要代码

`product` 微服务在 `ProductService` 中调用 `ShopClient`，获取店铺信息。

```java
// ProductService.java
ApiResponse<ShopSnapshot> response = shopClient.findByMerchantId(merchantId);
ShopSnapshot shop = response.data();
```

在请求端，`product` 声明自己需要调用什么接口。

```java
// ShopClient.java
@FeignClient(name = "shop-service", url = "${shop-service.base-url}",
        configuration = ShopClientConfiguration.class)
public interface ShopClient {
    @GetMapping("/api/internal/merchants/{merchantId}/shop")
    ApiResponse<ShopSnapshot> findByMerchantId(@PathVariable Long merchantId);
}
```

在接收端，`shop` 提供对应的接口。这里的 `X-Internal-Service-Token` 用于内部服务的鉴权，没有也可以，不是 OpenFeign 里的实现。

```java
// InternalShopController.java
@RestController
@RequestMapping("/api/internal")
public class InternalShopController {
    @GetMapping("/merchants/{merchantId}/shop")
    ApiResponse<ShopSnapshotView> getShopByMerchantId(
            @PathVariable Long merchantId,
            @RequestHeader("X-Internal-Service-Token") String token) {
        requireInternalToken(token);
        Shop shop = service.getShopByMerchantId(merchantId);
        return ApiResponse.ok(ShopSnapshotView.of(shop));
    }
}
```

这样，我们很容易就实现了一个简单的跨服务数据访问逻辑。

### 环境配置

上面展示的是流程主线，在实现上还需要做以下一些环境配置工作。

#### 引入 OpenFeign 依赖

在 `product` 的 `pom.xml` 中引入 OpenFeign。

```xml
<!-- pom.xml -->
<dependency>
    <groupId>org.springframework.cloud</groupId>
    <artifactId>spring-cloud-starter-openfeign</artifactId>
</dependency>
```

#### 启用客户端扫描

在启动类或配置类上声明 `@EnableFeignClients`。

```java
// ProductApplication.java
@SpringBootApplication(scanBasePackages = "cn.edu.ecnu.oomall")
@MapperScan("cn.edu.ecnu.oomall.product.repository")
@EnableFeignClients(basePackages = "cn.edu.ecnu.oomall.product.client")
public class ProductApplication {
    // ...
}
```

`@EnableFeignClients` 触发接口扫描和代理对象注册。这里指定的包就是 `ShopClient` 所在的包。

#### 配置目标服务地址

在 `product` 的 `application.yaml` 中配置目标服务地址。

```yaml
# application.yaml
shop-service:
  base-url: ${SHOP_SERVICE_BASE_URL:http://127.0.0.1:8082}
```

上面 `@FeignClient` 中的 `url` 就是从这里读取的。

## 小结

OpenFeign 是 Java 的声明式 HTTP 客户端。这里用的是 Spring Cloud OpenFeign，开发者使用 Java 接口和 Spring MVC 注解描述远程 HTTP API，框架会在应用启动时创建该接口的代理对象。调用接口方法时，代理对象负责构造 HTTP 请求、发送请求、接收响应并反序列化 JSON。

它解决的问题是让服务间的同步 HTTP 调用具有清晰的类型、统一的配置和较少的重复代码。它适合服务间即时查询或校验。
