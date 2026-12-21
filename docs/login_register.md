# Spring Security：鉴权与注册登录

## 什么是鉴权

用户向平台发送请求时，平台常常需要判断用户的身份。例如，只有商户可以上架商品，普通顾客不行；只有管理员可以审核商铺。另外，平台也需要根据登录信息判断当前请求来自谁，对应哪个用户 ID。所以，我们的业务中需要包含鉴权逻辑。

这里可以分成两件事：

- **认证（Authentication）**：判断你是谁，例如通过手机号和密码确认顾客身份。
- **授权（Authorization）**：判断你能做什么，例如是否具有顾客角色、地址是否属于你。

本文按请求过滤、登录会话、浏览器携带 Cookie、注册与登录的顺序，介绍基于 Session 的认证与授权，并用一个顾客注册登录的实现作为例子。

## Spring Security 如何过滤请求

Spring Security 是 Spring Boot 应用中常用的安全框架。它通过安全过滤器链处理请求，恢复登录身份，并根据接口规则检查访问权限。下面以 Session 保存登录身份、Service 校验手机号和密码的方式为例。

### 请求进入 Controller 前发生了什么

Spring Security 会使用容器中注册的 `SecurityFilterChain` 类型的 Bean，由 `FilterChainProxy` 负责选择匹配的链。

基于 Session 的请求处理流程如下：

1. HTTP 请求到来，Servlet 容器根据请求头中 Cookie 的 `JSESSIONID` 关联服务端 Session。
2. `FilterChainProxy` 选择匹配的安全过滤器链。
3. 链中的过滤器从 Session 恢复身份，并检查访问权限。
4. 检查通过后，请求继续进入 Controller。

过滤器链也可以有多条，但需要通过 `@Bean` 等方式注册到 Spring 容器中。多条链通常通过 `@Order` 指定优先级，通过 `securityMatcher(...)` 指定各自的匹配范围。每个请求只使用第一条匹配的链。

如果只配置一条链，且没有通过 `securityMatcher(...)` 限定范围，它默认匹配所有请求，再由链内的规则判断是否允许访问。后面的示例采用这种配置。

### 如何配置安全过滤器链

上面介绍了请求经过过滤器链的过程。要实现其中的身份恢复和权限检查，需要在定义 `SecurityFilterChain` Bean 时，通过 `HttpSecurity` 配置相关行为。

下面分别说明身份读取、接口权限和未登录响应这三项配置，再把它们组合到同一个方法中。

#### 配置身份读取方式

检查权限前，过滤器需要先知道当前用户是谁。登录成功时保存的身份位于安全上下文（`SecurityContext`）中，因此首先要指定：后续请求从哪里读取这份上下文。

```java
.securityContext(context -> context.securityContextRepository(contexts))
```

这里的 `contexts` 是 `HttpSessionSecurityContextRepository`，负责从 HTTP Session 中读取安全上下文。

它与 Controller 登录时的这句配套，后面会详细介绍：

```java
contexts.saveContext(context, request, response);
```

登录时保存，后续请求时读取，就能恢复用户身份和权限。示例中分别使用 `customerId` 和 `ROLE_CUSTOMER` 表示。

#### 配置接口访问权限

尝试恢复身份后，接下来要判断当前接口是否允许访问。有的接口允许匿名访问，有的要求登录并具有指定角色。这些规则配置在 `authorizeHttpRequests(...)` 中，通过 `requestMatchers(...)` 匹配请求，再指定访问条件。例如：

```java
.requestMatchers(...).permitAll()
```

`permitAll()` 表示不要求登录即可通过这里的授权检查。请求仍然需要经过其他过滤器、参数校验和业务逻辑，不代表一定成功。

```java
.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
```

这条规则允许 Servlet 容器的错误分派通过。例如，请求发生异常后，容器可能把它分派给错误处理逻辑，这时可以避免错误处理过程再次被权限检查拦截。

它允许的是 `ERROR` 类型的分派，不代表普通请求可以任意访问接口。

```java
.requestMatchers(...).hasRole("CUSTOMER")
```

这条规则要求请求具有顾客角色。`hasRole("CUSTOMER")` 默认检查的是 `ROLE_CUSTOMER`，正好对应登录时设置的权限：

```java
new SimpleGrantedAuthority("ROLE_CUSTOMER")
```

最后，`anyRequest().denyAll()` 拒绝其余未匹配的请求。链内的访问规则按顺序匹配，使用第一条匹配的规则。

#### 配置未登录时的响应

前面的规则决定了是否放行。如果请求匹配到需要顾客角色的接口，但没有有效登录身份，过滤器还需要决定如何告知客户端。下面通过异常处理配置，将这种情况设置为返回 HTTP `401`：

```java
.exceptionHandling(errors -> errors.authenticationEntryPoint(
    new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
```

`authenticationEntryPoint` 决定：接口需要登录，但当前没有有效登录身份时，如何响应。这里直接返回 HTTP `401 Unauthorized`。

例如，未登录访问地址接口：

```http
GET /api/addresses
```

请求会在进入 Controller 前被拦截。已登录但角色不满足要求时，通常返回 `403 Forbidden`。

**这项配置不要求所有接口必须登录。** 是否需要登录，仍由前面的访问规则决定；匿名访问 `permitAll()` 接口不会因此被拒绝。

#### 组合配置示例

下面以顾客注册、登录和地址接口为例，将这三项配置放进同一个 `SecurityFilterChain` Bean：

```java
// SecurityConfig.java
@Configuration
public class SecurityConfig {
    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            HttpSessionSecurityContextRepository contexts) throws Exception {
        return http
                .securityContext(context -> context.securityContextRepository(contexts))
                .requestCache(AbstractHttpConfigurer::disable)
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(errors -> errors.authenticationEntryPoint(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST,
                                "/api/customers", "/api/auth/sessions").permitAll()
                        .requestMatchers(HttpMethod.GET,
                                "/api/internal/customers/*/addresses/*",
                                "/actuator/health", "/actuator/health/**",
                                "/actuator/info").permitAll()
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/api/addresses", "/api/addresses/**",
                                "/api/auth/sessions/current").hasRole("CUSTOMER")
                        .anyRequest().denyAll())
                .build();
    }
}
```

## 登录时，身份如何保存到 Session

接下来看后续请求需要用到的会话是怎么建立的。**Session 保存在服务端，客户端收到的是 Session ID。**

主要流程如下：

1. 调用 `service.login(...)`，查询顾客、检查账号状态并验证密码，成功后取得 `customerId`。
2. 使用 `UsernamePasswordAuthenticationToken.authenticated(...)` 创建一份已认证的身份信息。
3. 使用 `SecurityContextHolder.createEmptyContext()` 创建安全上下文。
4. 使用 `context.setAuthentication(authentication)` 把身份放入上下文。
5. 使用 `SecurityContextHolder.setContext(context)`，让当前请求中的代码可以读取身份。
6. 使用 `contexts.saveContext(context, request, response)`，将上下文保存到服务端 Session，供后续请求恢复。

### 身份对象里保存了什么

假设登录顾客的 ID 是 `17`，创建的身份对象可以理解成一张身份卡：

```text
身份卡 authentication
    用户是谁：17（principal）
    密码：不保存（credentials 为 null）
    角色：顾客（ROLE_CUSTOMER）
    是否认证成功：是
```

`authenticated(...)` 本身不校验密码，而是记录前面 Service 已经校验成功的结果。这里的 Token 是服务端 Java 对象，没有被编码为 JWT 发给浏览器。

### 当前请求与后续请求，分别从哪里取身份

`SecurityContextHolder` 提供当前执行线程读取安全上下文的统一入口。默认情况下，上下文与线程绑定，可以先理解为让处理当前请求的代码知道“用户是 17”。请求结束后，框架会清理线程中的上下文。

为了让下一个请求也能恢复身份，还需要通过 `HttpSessionSecurityContextRepository` 将上下文保存到 Session：

```text
客户端 Cookie
    JSESSIONID=abc123
          │
          ▼
服务端 Session abc123
    └─ SecurityContext
        └─ Authentication
            ├─ principal：17
            └─ authorities：[ROLE_CUSTOMER]
```

下次客户端携带 `JSESSIONID=abc123` 请求时，Spring Security 就能从对应 Session 恢复身份。

### 如何在登录接口中保存身份

```java
// CustomerController.java
@PostMapping("/auth/sessions")
@ResponseStatus(HttpStatus.CREATED)
ApiResponse<Void> login(
        @Valid @RequestBody LoginRequest credentials,
        HttpServletRequest request,
        HttpServletResponse response) {
    Long customerId = service.login(credentials.mobile(), credentials.password());

    // 只作废当前请求关联的旧会话，不会清除其他设备的会话。
    var previous = request.getSession(false);
    if (previous != null) {
        previous.invalidate();
    }

    var authentication = UsernamePasswordAuthenticationToken.authenticated(
            customerId, null,
            List.of(new SimpleGrantedAuthority("ROLE_CUSTOMER")));
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication);
    SecurityContextHolder.setContext(context);
    contexts.saveContext(context, request, response);
    return ApiResponse.ok(null);
}
```

`ApiResponse<Void>` 表示返回统一响应对象，但没有具体业务数据，`data` 为 `null`。成功时返回 HTTP `201 Created`，会话 ID 通过 Cookie 传递。

## 浏览器如何保存 Cookie，并在下次访问时携带

浏览器怎么得知 Session ID、保存为 Cookie，并在下次访问时带上呢？

这是 Servlet 容器和浏览器自动配合完成的，所以业务代码不用手动写 Cookie。

保存安全上下文时，如果需要创建 Session，Servlet 容器会生成 Session ID，并在响应头中加入 `Set-Cookie`。响应头示意如下：

```http
Set-Cookie: JSESSIONID=abc123
```

浏览器内置了 Cookie 处理机制，收到响应后会按规则保存 Cookie。下次请求符合 Cookie 的域、路径、`SameSite`、`Secure` 等条件时，浏览器会自动携带：

```http
GET /api/addresses
Cookie: JSESSIONID=abc123
```

### 访问时，如何根据 Session ID 找到 customerId

浏览器带上 Cookie 后，服务端怎么知道这次请求属于哪个用户？这就回到前面“Spring Security 如何过滤请求”的流程。关键在于，**Session ID 与用户身份的对应关系保存在服务端，是登录时保存安全上下文建立的。**

假设顾客 `17` 登录时创建了 ID 为 `abc123` 的 Session。后续请求的读取过程如下：

1. Servlet 容器根据 Cookie 中的 `JSESSIONID=abc123`，找到它管理的对应 `HttpSession`。
2. `HttpSessionSecurityContextRepository` 从 Session 的 `SPRING_SECURITY_CONTEXT` 属性中读取登录时保存的 `SecurityContext`。
3. Spring Security 将恢复的上下文提供给当前请求，其中的 `Authentication` 包含用户 ID 和角色，过滤器据此检查权限。
4. 权限检查通过后进入 Controller，`@AuthenticationPrincipal` 将 `Authentication` 中的 `principal` 注入参数。因为登录时放入的是 `customerId`，这里得到的就是 `17L`。

```text
请求头 Cookie：JSESSIONID=abc123
    ↓ Servlet 容器根据会话 ID 查找
HttpSession abc123
    ↓ 读取 SPRING_SECURITY_CONTEXT 属性
SecurityContext
    ↓ getAuthentication()
Authentication
    ↓ getPrincipal()
customerId = 17L
```

也就是说，`customerId` 既不是从 Session ID 字符串中解析出来的，也不需要每次根据 Session ID 查询用户表。它是登录成功后存入 Session 的身份信息。使用默认的内存会话管理时，这份关系保存在服务端内存中。

Controller 可以直接用注解接收这个身份，例如地址接口中的参数：

```java
// CustomerController.java
@AuthenticationPrincipal Long customerId
```

这个注解的取值效果，可以近似理解为：

```java
Long customerId = (Long) SecurityContextHolder.getContext()
        .getAuthentication()
        .getPrincipal();
```

如果 Cookie 没有携带有效的会话 ID，或者对应 Session 已失效，就无法从该会话恢复登录身份。此时访问要求登录的接口，会被前面配置的权限检查拦截并返回 HTTP `401`。

## 注册与登录需要处理什么

前面介绍了登录身份的保存与恢复，接下来看看注册时如何保存密码，以及登录时如何校验密码。下面继续以手机号注册登录为例。

### 注册时，如何保存用户和密码

注册部分要解决的问题是如何把用户的信息存下来。方法就是先校验用户提交的信息，再写入数据库。

例如，可以在 Controller 中通过 `@Valid` 执行参数校验，在 Service 中去掉手机号首尾空白，并查询手机号是否已注册；如果已注册，就报错。接着生成密码哈希、去掉姓名首尾空白，并保存用户。

这里需要注意密码的处理：数据库中不应该存储明文密码，而是保存哈希值。以 BCrypt 为例，配置 `BCryptPasswordEncoder` 后，注册时调用 `encoder.encode(password)`，登录时调用 `encoder.matches(...)` 验证。

**BCrypt 包含随机盐，不能每次重新调用 `encode()`，再直接比较两个哈希字符串是否相等。** `matches()` 会利用已保存哈希中的盐和参数完成校验。哈希处理可以降低数据库泄露后的密码暴露风险，但不能保证弱密码无法被猜出。

例如，注册接口接收用户信息，调用 Service 保存用户，再返回结果：

```java
// CustomerController.java
@PostMapping("/customers")
@ResponseStatus(HttpStatus.CREATED)
ApiResponse<CustomerView> register(@Valid @RequestBody RegisterRequest request) {
    Customer customer = service.register(
            request.mobile(), request.password(), request.name());
    CustomerView view = CustomerView.of(customer);
    return ApiResponse.ok(view);
}
```

Service 中的保存逻辑如下：

```java
// CustomerService.java
public Customer register(String mobile, String password, String name) {
    mobile = mobile.trim();
    if (customers.existsByMobile(mobile)) {
        throw new BusinessException(
                "MOBILE_EXISTS", HttpStatus.CONFLICT, "mobile already registered");
    }
    String encodedPassword = encoder.encode(password);
    String trimmedName = name.trim();
    Customer customer = new Customer(mobile, encodedPassword, trimmedName);
    customers.insert(customer);
    return customer;
}
```

注册和登录是两个独立步骤。这个示例在注册成功后只创建用户；如果希望注册后自动登录，还需要执行建立登录会话的逻辑。

### 登录时，如何验证身份并返回用户 ID

Controller 建立会话的过程前面已经讲过，这里看 Service 如何取得可信的 `customerId`。它需要先根据手机号查找顾客，再检查账号状态和密码，全部通过后才返回 ID。

```java
// CustomerService.java
public Long login(String mobile, String password) {
    String trimmedMobile = mobile.trim();
    Optional<Customer> optionalCustomer = customers.findByMobile(trimmedMobile);
    if (optionalCustomer.isEmpty()) {
        throw invalidCredential();
    }
    Customer customer = optionalCustomer.get();
    if (!"NORMAL".equals(customer.getStatus())) {
        throw new BusinessException(
                "CUSTOMER_DISABLED", HttpStatus.FORBIDDEN, "customer disabled");
    }
    if (!encoder.matches(password, customer.getPassword())) {
        throw invalidCredential();
    }
    return customer.getId();
}
```

手机号不存在或密码错误时，`invalidCredential()` 生成 HTTP `401 Unauthorized` 对应的业务异常；账号被禁用时返回 `403 Forbidden`。只有校验成功，Controller 才会继续创建登录身份并保存到 Session。
