# Product 基础功能设计

## 目标

实现 `product` 微服务中已经在 `customer` 与 `shop` 模块练习过的业务结构：商品数据建模、MyBatis XML、Flyway、Redis Session 鉴权、角色校验、分页、状态迁移与 MySQL 集成测试。

本轮不实现库存原子扣减、库存归还、Redis 商品缓存、RocketMQ、Elasticsearch、订单内部接口和 `ShopClient`。

## 范围

### 数据模型

`goods_product` 保存：`id`、`shop_id`、`name`、`description`、`price`、`stock`、`status`、`reject_reason`、`auditor_id`、`audit_time`、`gmt_create`、`gmt_modified`。

金额单位为分。`ProductStatus` 包含 `DRAFT`、`REJECTED`、`OFFLINE`、`ONLINE`。

状态转换如下：

- 创建商品：`DRAFT`；
- 管理员批准：`DRAFT -> OFFLINE`；
- 管理员拒绝：`DRAFT -> REJECTED`；
- 商户修改：仅允许 `DRAFT` 或 `REJECTED`，修改后为 `DRAFT`；
- 商户上线：`OFFLINE -> ONLINE`；
- 商户或管理员下线：`ONLINE -> OFFLINE`。

### 临时店铺归属方案

创建请求暂时接收 `shopId`。Service 从 Session 取得 `merchantId`，并在应调用 `ShopClient` 验证“店铺归属且上线”的位置保留 `TODO`。

这意味着当前 Product 服务无法防止商户提交其他店铺的 `shopId`，也无法判断店铺是否 `ONLINE`。该限制必须在下一阶段实现 `ShopClient` 后移除；它不能用于正式生产授权。

### HTTP 接口

公共接口：

- `GET /api/products`：只返回 `ONLINE` 商品，支持 `name`、`page`、`pageSize`；
- `GET /api/products/{productId}`：只返回 `ONLINE` 商品详情。

商户接口：

- `POST /api/products`：创建商品；
- `GET /api/merchant/products`：分页查看当前商户创建的商品；
- `GET /api/merchant/products/{productId}`：查看自己的商品；
- `PUT /api/merchant/products/{productId}`：修改自己的 `DRAFT` 或 `REJECTED` 商品；
- `PUT /api/merchant/products/{productId}/online`：上线自己的商品；
- `PUT /api/merchant/products/{productId}/offline`：下线自己的商品。

管理员接口：

- `GET /api/product-review-queue`：按可选 `status`、`name` 分页查询；
- `PUT /api/products/{productId}/review`：批准或拒绝 `DRAFT` 商品；
- `PUT /api/products/{productId}/offline`：下线 `ONLINE` 商品。

`MerchantController` 与 `PlatformAdminController` 分开，遵循 shop 模块的控制器拆分方式。每个写请求只返回更新后的商品视图。

## 实现边界

- `ProductApplication` 使用 `@MapperScan`；
- Product 的 `SessionFilter` 从 `X-Session-Id` 读取 Redis 中已有的 `session:{id}`，写入并最终清除 `UserContext`；
- Repository 通过 MyBatis XML 完成查询、插入、更新与分页；
- Service 负责所有身份、归属、状态与字段规则；Controller 不直接调用 Mapper；
- 使用 `BusinessException` 与已有统一响应格式；
- 不创建商品缓存，也不加入 `stock_operation_record`，因为本轮没有库存操作。

## 验收与测试

- Repository Integration：插入回填 ID、按状态和名称过滤、分页总数、限定 `shop_id` 查询；
- Service Integration：状态转换、非法状态、商户越权、管理员审核；
- Controller Test：未登录、错误角色、请求字段校验、公共查询仅返回 `ONLINE`；
- Product 模块的 MySQL Testcontainer 自行启动数据库，绝不连接开发中的 Kubernetes MySQL。

