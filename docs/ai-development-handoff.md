# tiny-oomall：给接手模型的开发交接

> 最后核对：2026-10-21。本文是开始任务时的导航，不替代代码和测试；当本文与当前工作区冲突时，以工作区、测试和最近提交为准。

## 1. 项目是什么

这是一个 Java 17 / Spring Boot 3.3 的教学型微服务商城。目标不是堆功能，而是完成可独立运行、可测试、边界清楚的最小交易闭环：

```text
商户申请店铺 → 平台审核 → 商户发布商品
→ 顾客下单并支付 → 商户发货 → 顾客确认收货
```

范围外：优惠、退款/售后、物流、运费、仓储、配送轨迹。金额用“分”的整数，禁止 `double`；时间使用 `Instant` 或带明确时区的类型。

## 2. 当前真实进度

| 模块 | 当前状态 | 接手时的重点 |
| --- | --- | --- |
| `core` | 已有统一响应、认证上下文和异常处理 | 只放真正跨服务复用的稳定类型 |
| `customer` | 已实现注册、登录、退出、地址 | 后续购物车应经公开 Product 契约调用 |
| `shop` | 已实现商户注册/登录、店铺申请、平台审核、上下线 | 已新增按商户查询店铺的内部服务方法 |
| `product` | 正在完成商品基础、库存与 Shop OpenFeign 调用 | 工作区存在未提交的新代码与测试，先阅读再改 |
| `prodorder`、`payment`、`elasticsearch`、`gateway` | 仍主要是工程骨架 | 按实验顺序逐步实现，不能跳过契约与测试 |

`docs/implementation-map.md` 中“当前仓库没有代码实现”的旧句已经失效，不可据此判断进度。

## 3. 必读顺序

每次接新任务，按下面顺序读取，读到足以限定本次改动为止：

1. `README.md`：范围、模块、启动入口。
2. `docs/simple-mall-engineering-lab.md`：业务主线与实验阶段。
3. `docs/requirements-and-uml.md`：相关角色、状态机、用例和验收场景。
4. `docs/architecture.md`：不可突破的边界。
5. `docs/development-manual.md`：API、错误码、分层、测试标准。
6. `docs/implementation-map.md`：模块推荐顺序与产物。
7. 任务涉及的现有 Controller、Service、Domain、Repository、迁移与测试。

跨服务 HTTP 调用还要读 `docs/openfeign-notes.md`；消息和最终一致性还要读 `docs/message-contracts.md`。

## 4. 不能破坏的约束

- 一个服务只访问自己的数据库；禁止跨库 SQL、导入别的服务 Entity，或绕过 HTTP/MQ 读取别的服务数据。
- 分层固定为 `Controller/Adapter → Service → Domain/Repository`。Controller 只做协议、校验、获取身份和组装响应；不能直接调用 Mapper。
- 外部和内部 API 都是契约。改 URL、字段、状态码、`errNo`、幂等语义前，必须同步更新调用方、示例和测试。
- 响应使用 `ApiResponse`；失败不能只返回 HTTP 200。具体映射以开发手册为准。
- 写操作必须检查登录身份、角色、资源归属和状态；客户端传来的 `shopId`、`customerId` 等不是可信授权依据。
- Flyway 已执行的迁移不可修改；表结构变更只能新增更高版本的迁移文件。
- Redis 是派生数据，必须能由事实数据库恢复；MQ 消费按 `eventId` 幂等，消息 DTO 不得直接序列化 Entity。
- 工作区目前有用户未提交的 Product、文档和 Shop 相关改动。开始前运行 `git status --short`，只动本任务涉及的文件；绝不执行 `git reset --hard`、`git checkout --` 或清理未知文件。

## 5. 推荐工作循环

1. 用一句话复述目标、影响模块和验收条件；若任务含糊，先提出一个最关键的问题。
2. 读取相邻实现与测试，运行 `git status --short` 和相关现有测试，建立基线。
3. 先补一个能暴露缺失行为的失败测试，再做最小实现；不做与任务无关的重构。
4. 对每个写接口至少考虑：成功、参数非法、未登录、角色错误、越权、状态不允许；不适用时说明原因。
5. 先跑最窄的测试，再跑模块回归；最后检查差异和格式。
6. 用固定模板交付结果（见 `docs/ai-agent-playbook.md`）。

## 6. 常用命令

在仓库根目录运行。根工程是 Maven 聚合工程，不能执行 `mvn spring-boot:run`。

```bash
# 读取当前未提交改动；这是每个任务的第一步
git status --short

# 针对一个模块的快速回归（把 product 换成 customer 或 shop）
mvn -pl core,product -am test

# 构建单个业务服务
mvn -pl core,product -am package -DskipTests

# 核查空白与补丁范围
git diff --check
git diff --stat
```

本地运行的基础设施和端口以 `README.md` 为准：Customer 默认 `8081`，Shop 默认 `8082`，Product 的配置与当前 `product/src/main/resources/application.yaml` 保持一致。不要猜测端口、数据库名或环境变量。

## 7. 当前最自然的下一步

优先把 Product 的现有未提交实现收口：核对 Shop 内部 API、OpenFeign 失败映射、商品/库存规则、迁移与测试是否闭环。通过 Product 回归后，再按 `implementation-map.md` 推进 Customer 购物车；订单、支付、MQ、搜索与 Gateway 必须在各自前置契约和阶段完成后再开始。
