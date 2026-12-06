# Spring Boot 鉴权笔记

商家登录后，浏览器可以发出 `PUT /api/merchant/products/100` 修改商品。如果发请求的人知道某个商品的 ID，后端凭什么允许他修改？要回答这个问题，得从登录拿到的凭证一路跟到数据库查询。下面用 tiny-oomall 的商品管理代码走一遍。

## 1. 为什么登录以后还要鉴权

登录和修改商品是两次独立的 HTTP 请求。浏览器第二次发请求时，需要拿出一个后端能够验证的凭证。后端凭这个凭证找回调用者的身份，再决定他能否做这件事。

- **认证（Authentication）**回答「你是谁」。比如服务端查到来访者是商家 `42`。
- **授权（Authorization）**回答「你可以做什么」。比如只有商家可以进商品管理接口，而且商家 `42` 只能修改自己店铺的商品。

这两条授权规则的范围不同。判断角色，一般只需要当前用户的身份信息。判断商品归属，还需要查业务数据。假设商家 `42` 的店铺是 `7`，而商品 `100` 属于店铺 `8`。商家身份依然有效，这次修改仍会因为归属校验而被拒绝。

## 2. Spring Boot 应用通常把检查放在哪里

在 Servlet 版 Spring MVC 应用里，请求先经过过滤器，再进入 Controller。过滤器适合做多个接口都需要的事，比如读取凭证、恢复当前用户身份。Controller 或 Service 拿到身份后，就能执行具体的权限规则。 [Spring Security 的 Servlet 架构](https://docs.spring.io/spring-security/reference/servlet/architecture.html)

```text
HTTP 请求
  → Filter       读取凭证，恢复身份
  → Controller   匹配接口，校验访问条件
  → Service      查业务数据，校验资源归属
```

项目接入 **Spring Security** 时，常用 `SecurityFilterChain` 配置 Web 安全规则。认证成功后的用户和权限信息以 `Authentication` 的形式放在 `SecurityContext` 中，后续代码可从 `SecurityContextHolder` 取出。可以用 `authorizeHttpRequests` 配置哪些 URL 需要登录或特定角色。像商品归属这样的规则需要业务数据，通常由业务代码或调用业务数据的授权逻辑来判断。 [认证架构](https://docs.spring.io/spring-security/reference/servlet/authentication/architecture.html) · [请求授权](https://docs.spring.io/spring-security/reference/servlet/authorization/authorize-http-requests.html)

当前仓库里，`shop` 用 Spring Security 的 BCrypt 组件校验密码。商品管理这条链路使用项目自己的 Servlet `SessionFilter`、`UserContext` 和 Controller 检查。读源码时可以先从这几个类入手。 [shop 的 SecurityConfig](../shop/src/main/java/cn/edu/ecnu/oomall/shop/config/SecurityConfig.java) · [product 的 SecurityConfig](../product/src/main/java/cn/edu/ecnu/oomall/product/config/SecurityConfig.java)

## 3. 跟一次商家修改商品的请求

### 第一步 登录时把会话写入 Redis

客户端向 `shop` 发送 `POST /api/auth/sessions`。登录方法按手机号查商家，检查账号状态，再用 BCrypt 校验密码。通过后，`shop` 生成一个随机 Session ID，并把会话写入 Redis，设置过期时间。假设商家 ID 是 `42`，Redis 里的数据形状如下。 [MerchantService.login()](../shop/src/main/java/cn/edu/ecnu/oomall/shop/service/MerchantService.java#L55)

```text
键  session:<随机 ID>
值  42:MERCHANT
```

客户端收到的是 Session ID 和过期时间。接下来调用商品接口时，它把这个 ID 放进 `X-Session-Id` 请求头。Session ID 是客户端持有的凭证，`42:MERCHANT` 是服务端根据凭证查到的身份。

### 第二步 在过滤器里从会话恢复身份

`product` 的 `SessionFilter` 是 Spring 管理的 Servlet 过滤器。请求到达时，Servlet 容器先调用它的 `doFilter()`。过滤器拿到非空的 `X-Session-Id` 后，调用 `ProductService.authenticate(sessionId)`。真正访问 Redis 的是这一行。 [SessionFilter.doFilter()](../product/src/main/java/cn/edu/ecnu/oomall/product/config/SecurityConfig.java#L25) · [ProductService.authenticate()](../product/src/main/java/cn/edu/ecnu/oomall/product/service/ProductService.java#L165)

```java
String value = values.get("session:" + sessionId);
```

查到 `42:MERCHANT` 后，代码将它转成 `UserToken(42L, Role.MERCHANT)`。过滤器把这个对象放进 `UserContext`，再调用 `chain.doFilter(request, response)` 把请求交给后续处理。这里的 `UserToken` 是服务端代码在本次请求中使用的身份对象。

`UserContext` 用 `ThreadLocal` 保存身份。当 Controller 在同一个线程执行时，可以直接取出它。Servlet 容器会复用工作线程，所以过滤器在 `finally` 中调用 `UserContext.clear()`，确保这次请求结束后不会把身份留给下一个请求。 [UserContext](../core/src/main/java/cn/edu/ecnu/oomall/core/auth/UserContext.java)

### 第三步 用 `requireMerchant()` 检查角色

进入 `PUT /api/merchant/products/{productId}` 后，Controller 执行下面这行代码。 [MerchantController.reviseProduct()](../product/src/main/java/cn/edu/ecnu/oomall/product/web/MerchantController.java#L66)

```java
UserToken token = requireMerchant();
```

`requireMerchant()` 先调用 `UserContext.require()` 取出身份，再检查 `token.role()` 是否为 `Role.MERCHANT`。通过后，Controller 把 `token.userId()` 当作 `merchantId` 交给 Service。商家 ID 来自服务端恢复的身份，商品 ID 来自客户端指定的 URL。两个 ID 分别告诉 Service「谁在操作」和「要操作哪个商品」。

### 第四步 用店铺 ID 检查商品归属

`reviseProduct()` 先调用 `ownedProduct(merchantId, productId)`。这个方法先向 `shop` 查商家对应的店铺，再调用 `products.findByIdAndShopId(productId, shopId)`。以店铺 `7`、商品 `100` 为例，数据库要找到一条商品 ID 和店铺 ID 都匹配的记录，修改才会继续。若店铺查询成功，但在这个店铺下查不到目标商品，代码返回 `403 PRODUCT_FORBIDDEN`。 [ProductService.ownedProduct()](../product/src/main/java/cn/edu/ecnu/oomall/product/service/ProductService.java#L182)

## 4. product 调用 shop 时如何鉴权

上一步有一次新的 HTTP 请求。客户端向 `product` 发送的请求代表商家操作，而 `product` 向 `shop` 发送的请求需要内部接口的访问权限。按发送到接收的顺序看，有三步。

1. **Feign 构造请求。** `ProductService.findMerchantShop()` 调用 `shopClient.findByMerchantId(42)`。Feign 根据接口上的注解向配置好的 `shop` 地址发送 `GET /api/internal/merchants/42/shop`。 [ShopClient](../product/src/main/java/cn/edu/ecnu/oomall/product/client/ShopClient.java) · [OpenFeign 技术笔记](openfeign-notes.md)
2. **拦截器加请求头。** `ShopClientConfiguration` 从 `product` 的 `internal.service-token` 读取值，在出站 HTTP 请求中加入 `X-Internal-Service-Token`。两个服务都可以通过 `INTERNAL_SERVICE_TOKEN` 环境变量设置该值，运行时解析出的值需要一致。 [ShopClientConfiguration](../product/src/main/java/cn/edu/ecnu/oomall/product/client/ShopClientConfiguration.java) · [product 配置](../product/src/main/resources/application.yaml) · [shop 配置](../shop/src/main/resources/application.yaml)
3. **接收方检查后再查数据。** `InternalShopController` 取出请求头，用 `MessageDigest.isEqual()` 与自己配置的值比对。值不匹配时返回 `401 INTERNAL_AUTH_REQUIRED`。通过后才按路径中的商家 ID 查店铺，返回 `shopId`、`merchantId` 和 `status`。 [InternalShopController](../shop/src/main/java/cn/edu/ecnu/oomall/shop/web/InternalShopController.java#L32)

```text
客户端 ── X-Session-Id ───────────────► product
                                        查 Redis，恢复商家身份
product ── X-Internal-Service-Token ──► shop
                                        比对共享 Token，允许访问内部接口
```

共享 Token 表示调用方持有内部凭证。多个服务共用同一个值时，`shop` 无法仅靠这个请求头区分具体是哪一个服务发来的请求。这里的 `merchantId` 由 `product` 从用户身份中取得并填入路径，供 `shop` 查数据。把这两种凭证分开看，就能理解为什么已有 Session 的认证可以直接查 Redis，而修改商品还要等 `shop` 返回店铺信息。

## 5. 调试时先确认请求停在哪一步

可以先在 `SessionFilter.doFilter()`、`MerchantController.requireMerchant()` 和 `ProductService.findMerchantShop()` 各放一个断点，然后比较几种情况。

- **没带 Session ID。** 过滤器会放行到 Controller。商家接口取不到身份，当前项目的异常处理器会返回 `401 AUTH_REQUIRED`。有效会话对应的角色不符合要求时，`requireMerchant()` 也走这个响应。 [GlobalExceptionHandler](../core/src/main/java/cn/edu/ecnu/oomall/core/exception/GlobalExceptionHandler.java#L26)
- **带了已过期的 Session ID。** Redis 查不到记录，异常从过滤器内抛出，Controller 断点不会命中。过滤器发生在 Spring MVC 的 Controller 调用之前，因此不能假设也会得到相同的 JSON 错误响应。 [SessionFilter.doFilter()](../product/src/main/java/cn/edu/ecnu/oomall/product/config/SecurityConfig.java#L25)
- **商家身份有效，但商品不属于他的店铺。** 请求会走到商品归属查询，在 `ownedProduct()` 返回 `403 PRODUCT_FORBIDDEN`。
- **商品接口需要查店铺时，shop 不可用。** Redis 仍可完成会话认证。随后跨服务调用失败，若抛出连接失败等 `FeignException`，当前代码会将它转换成 `503 DEPENDENCY_UNAVAILABLE`。 [ProductService.findMerchantShop()](../product/src/main/java/cn/edu/ecnu/oomall/product/service/ProductService.java#L200)
