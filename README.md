# tiny-oomall

tiny-oomall 是一个覆盖需求、设计、实现、测试和部署的 Spring Boot 商城教学项目。

当前包含顾客、店铺、商品、订单和商品搜索服务。Java 包名统一为 `cn.edu.ecnu.oomall`。

## 快速启动

Windows 开发环境的安装检查、PowerShell 启动命令和测试步骤见 [Windows 本地开发](docs/windows-development.md)。

`tiny-oomall` 根工程是 Maven 聚合工程，请在具体业务模块启动 Spring Boot。`messaging` 是订单、商品和搜索共用的消息库，无需单独启动。

### 实验 7～9

- 顾客使用下单时的 `JSESSIONID` 调用 `PUT /api/orders/{id}/confirm-payment`，无需请求体。发货后仍用 `PUT /api/orders/{id}/confirm` 确认收货。
- 订单库使用新的 V1 建表基线，适用于空库。已执行旧版迁移的数据库需要单独处理结构和 Flyway 历史，不能直接升级。
- 订单服务在 `order_order.timeout_published_at` 记录超时消息发送时间，商品服务使用独立的 `event_publish_record`。设置 `ROCKETMQ_NAME_SERVER`（默认 `localhost:9876`），确保应用也能连接 Broker 公布的地址。若 Broker 禁止自动建 Topic，需预建 `order-timeout-v1` 和 `product-changed-v1`。发送失败的记录会自动重试。
- 手动取消和超时关单均在提交后同步归还库存。归还失败时，订单详情返回 `stockRestorePending=true`，顾客可再次调用 `PUT /api/orders/{id}/cancel`。订单服务默认每轮结束 10 秒后扫描一次到期的库存补偿记录，每批最多 50 条。成功后删除记录，失败后延长重试间隔，最长 10 分钟。
- 订单超时仅由 RocketMQ 定时消息触发。Broker 需开启 `timerWheelEnable=true`，并支持至少 30 分钟的定时投递。请监控 `prodorder-timeout-v1` 消费组的积压和死信，重试耗尽后需要排障并重投，发布器只扫描尚未发出超时消息的待支付订单，不负责关单。
- 搜索服务通过 `search-products-v1` 消费商品变更。消息重试耗尽时记录 `Dead letter alert` 错误日志。修复原因后可从对应的 `%DLQ%<消费组>` 将原消息投回原 Topic，保留原 Tag 和事件 ID。
- 搜索服务默认监听 8086，使用 `ELASTICSEARCH_URL`（默认 `http://localhost:9200`）和 `PRODUCT_SERVICE_BASE_URL`（默认 `http://localhost:8083`）。本地可用 `./scripts/run-local.ps1 -Module elasticsearch` 启动。管理员会话使用与店铺服务相同的 Redis，内部令牌 `INTERNAL_SERVICE_TOKEN` 需与商品服务一致。
- 已有商品首次接入时，携带平台管理员的 `X-Session-Id` 调用 `POST /internal/products/rebuild`，再用 `GET /internal/products/rebuild/{taskId}` 查询进度。重建期间查询仍使用原索引。实验按单实例运行，任务状态保存在进程内，重启后可重新发起任务。
- 匿名搜索示例为 `GET /products?name=编程&shopId=7&page=0&size=10`。本地也可直接访问 `/api/search/products`。下单时仍由订单服务重新读取商品快照并校验库存。

启动 Docker 后运行 `mvn -pl prodorder,product,elasticsearch -am test`。若新版 Docker 拒绝 Testcontainers 的旧 API，可加 `"-Dapi.version=1.44"`。

### 基础设施与本地服务

先部署基础设施：

```bash
kubectl apply -f k8s/infrastructure.yaml
kubectl -n tiny-oomall wait --for=condition=ready pod -l app=mysql --timeout=180s
```

```bash
kubectl -n tiny-oomall port-forward service/mysql 3307:3306
```

```bash
kubectl -n tiny-oomall port-forward service/redis 6380:6379
```

单独启动 `customer` 只需保持 MySQL 端口转发；启动 `shop` 时也需要 Redis。

启动 `shop`：

```bash
mvn -pl core,shop -am package -DskipTests
java -jar shop/target/shop-0.1.0-SNAPSHOT.jar
```

验证 `shop`：

```bash
curl http://127.0.0.1:8082/actuator/health
```

启动 `customer` 时覆盖默认数据库连接端口。

```bash
mvn -pl core,customer -am package -DskipTests
env SPRING_DATASOURCE_URL='jdbc:mysql://localhost:3307/customer?useUnicode=true&characterEncoding=utf8&serverTimezone=UTC' \
  java -jar customer/target/customer-0.1.0-SNAPSHOT.jar
```

验证 `customer`：

```bash
curl http://127.0.0.1:8081/actuator/health
```

`customer` 默认监听 `8081`，`shop` 默认监听 `8082`；健康检查均为 `GET /actuator/health`。业务接口统一前缀为 `/api`，顾客登录后使用 `JSESSIONID` Cookie，商家会话通过 `X-Session-Id` 传递。接口调用示例见 [examples/customer-api-curl.sh](examples/customer-api-curl.sh) 与 [examples/shop-api-curl.sh](examples/shop-api-curl.sh)。基础设施由 [k8s/infrastructure.yaml](k8s/infrastructure.yaml) 部署到 `tiny-oomall` 命名空间。

## 终止服务

业务服务和两个端口转发均以前台方式运行。在对应终端按 `Ctrl-C` 即可停止。基础设施会继续在 Kind 集群中运行，供下次启动复用。

## 断点调试

先保持 MySQL 的端口转发运行，再执行：

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\run-local.ps1 -Module customer -DebugJvm
```

脚本会构建并启动 `customer`，同时在 `127.0.0.1:5005` 开放 JDWP 调试端口。IntelliJ IDEA 新建 `Remote JVM Debug`，Host 填 `localhost`、Port 填 `5005`；VS Code 可直接使用本地 `.vscode/launch.json` 中的调试配置。连接后可在 `CustomerController`、`CustomerService.login` 设置断点。

## 阅读入口

1. [tiny-oomall 精简商城系统设计与实现指导书](docs/simple-mall-engineering-lab.md)
   主线文档。直接说明系统模块、功能、流程、技术、测试和部署。
2. [开发实验手册](docs/development-manual.md)
   面向初级开发人员，按业务优先的实验顺序说明 API 契约、处理逻辑、测试验收、独立微服务条件和 OOMALL 代码参考。
3. [需求分析、用例与 UML 建模](docs/requirements-and-uml.md)
   保存系统边界、文字用例、活动图、系统顺序图、领域类图、状态机和验收矩阵。
4. [架构约束](docs/architecture.md)
   在出现跨模块协作后阅读。
5. [实现地图](docs/implementation-map.md)
   核对各模块的核心类、工程任务和测试产物。
6. [消息契约](docs/message-contracts.md)
   说明订单、商品和搜索之间的 RocketMQ 事件。

## 业务范围

系统只实现顾客、商户和平台管理员参与的最小交易闭环：

```text
商户申请店铺 → 平台审核 → 商户提交并上架商品
→ 顾客加入购物车 → 创建订单 → 确认订单（即已支付）
→ 商户标记发货 → 顾客确认收货
```

收货地址使用普通文本。项目不实现优惠、售后、退款、仓储、运费计算、配送渠道、运单和轨迹。

## 使用方式

开发一个模块时：

1. 从主指导书确认模块职责、功能、流程和技术；
2. 阅读相关用例与 UML；
3. 建立接口、迁移和自动化测试；
4. 完成实现并执行模块验收；
5. 按推荐顺序进行跨模块联调和部署。

需求、UML、接口、代码和测试必须保持可追踪关系。
