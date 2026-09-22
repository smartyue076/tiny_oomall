# Product 基础功能实施计划

> **供执行者使用：** 每个任务先写失败测试，再编写最小实现并验证通过。

**目标：** 建立可独立启动的 Product 基础服务，完成商品创建、查询、修改、审核、上下线以及相应的鉴权与测试。

**架构：** Product 采用与 Customer、Shop 一致的 Controller -> Service -> MyBatis Repository 分层。数据库事实存储在 `goods_product`；Redis 只保存已有 Session。创建时暂时接收 `shopId`，保留待实现 `ShopClient` 的 TODO。

**技术栈：** Spring Boot、Spring Validation、MyBatis XML、Flyway、MySQL、Redis、Spring Security Crypto、JUnit 5、AssertJ、Testcontainers。

**设计：** `docs/superpowers/specs/2026-09-22-product-basic-design.md`

## 全局约束

- 所有计划文档和代码注释使用中文；
- 不实现 ShopClient、原子库存、缓存、MQ、搜索或跨服务调用；
- 不修改用户尚未提交的现有业务文档；
- 写接口在 Service 层完成身份、资源归属和状态校验；
- 临时 `shopId` 方案必须保留安全限制 TODO。

### 任务 1：模块基础设施与数据库表

**文件：**
- 修改：`product/pom.xml`、`product/src/main/resources/application.yaml`、`product/src/main/java/cn/edu/ecnu/oomall/product/ProductApplication.java`
- 新建：`product/src/main/resources/db/migration/V1__create_product_table.sql`
- 测试：`product/src/test/java/cn/edu/ecnu/oomall/product/repository/ProductRepositoryIntegrationTest.java`

- [ ] 写一个插入商品后 ID 被回填、查询能读回字段的失败集成测试。
- [ ] 运行该测试，确认因 Mapper 和表尚不存在而失败。
- [ ] 添加与 Customer/Shop 对齐的依赖、数据源/Flyway/MyBatis/Redis 配置、Mapper 扫描和商品表。
- [ ] 运行测试，确认 Flyway 能创建表。

### 任务 2：Domain 与 MyBatis Repository

**文件：**
- 新建：`product/src/main/java/cn/edu/ecnu/oomall/product/domain/Product.java`
- 新建：`product/src/main/java/cn/edu/ecnu/oomall/product/domain/ProductStatus.java`
- 新建：`product/src/main/java/cn/edu/ecnu/oomall/product/repository/ProductRepository.java`
- 新建：`product/src/main/resources/mapper/ProductRepository.xml`
- 测试：`product/src/test/java/cn/edu/ecnu/oomall/product/repository/ProductRepositoryIntegrationTest.java`

- [ ] 写分页过滤和按店铺查询的失败测试。
- [ ] 运行测试，确认因 Repository 方法不存在而失败。
- [ ] 实现 `resultMap`、插入、按 ID 查询、按店铺查询、公开列表、审核队列、总数及状态更新 SQL。
- [ ] 运行 Repository 集成测试，确认通过。

### 任务 3：认证与商品 Service

**文件：**
- 新建：`product/src/main/java/cn/edu/ecnu/oomall/product/config/SecurityConfig.java`
- 新建：`product/src/main/java/cn/edu/ecnu/oomall/product/service/ProductService.java`
- 测试：`product/src/test/java/cn/edu/ecnu/oomall/product/service/ProductServiceIntegrationTest.java`

- [ ] 写审核状态转换、商户无法读取其他店铺商品、未上线商品不可公开读取的失败测试。
- [ ] 运行测试，确认因 Service 不存在或行为不完整而失败。
- [ ] 实现从 Redis 加载 `UserToken` 的 Filter、Service 的身份检查、商品规则和状态转换。
- [ ] 在创建商品方法保留 ShopClient 归属和店铺状态校验的 TODO。
- [ ] 运行 Service 集成测试，确认通过。

### 任务 4：三类 Controller 与 HTTP 测试

**文件：**
- 新建：`product/src/main/java/cn/edu/ecnu/oomall/product/web/ProductController.java`
- 新建：`product/src/main/java/cn/edu/ecnu/oomall/product/web/MerchantController.java`
- 新建：`product/src/main/java/cn/edu/ecnu/oomall/product/web/PlatformAdminController.java`
- 测试：`product/src/test/java/cn/edu/ecnu/oomall/product/web/ProductControllerTest.java`

- [ ] 写匿名访问公开列表成功、无 Session 创建商品失败、非法商品字段返回校验错误的失败测试。
- [ ] 运行 Controller 测试，确认因路由不存在而失败。
- [ ] 依照 Shop Controller 的 DTO、`@Valid`、`UserContext.require()` 与 `ApiResponse` 风格实现接口。
- [ ] 运行 Controller 测试，确认通过。

### 任务 5：示例、编译与回归

**文件：**
- 修改：`examples/product-api-curl.sh`

- [ ] 为商品创建、审核、上下线、公开查询和商户查询写 curl 示例。
- [ ] 运行 `mvn -pl core,product -am test`。
- [ ] 运行 `mvn -pl core,product -am package -DskipTests`。
- [ ] 检查 `git diff --check`，确保无格式错误。
