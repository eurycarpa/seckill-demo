# 秒杀系统核心示例代码（Spring Boot）

本仓库是基于 **Spring Boot 3.3 + Redisson** 构建的高并发抢票/秒杀系统核心示例代码。本示例完整保留了生产级全链路注释，旨在以最小可行化的方式演示高并发下的秒杀防御策略。

👉 **详细架构设计与踩坑分析请参阅我的博客文章**：[01 - 如何设计一个绝不超卖的秒杀系统？ (http://blog.heidong.icu/#/post/high-concurrency-ticket-system)](http://blog.heidong.icu/#/post/high-concurrency-ticket-system)


## 全链路拓扑（文章 §一 ~ §三）

```text
用户浏览器
    ↓
【CDN + WAF】静态 HTML/JS/CSS/图片，动态 API 不回源（§二）
    ↓
【F5】抗 DDoS（§三.1）
    ↓
【LVS DR】四层转发，出站绕过 LVS（§三.1）
    ↓
【Nginx】limit_req 单 IP 限流、SSE proxy_buffering off（§三.2、§五.1）
    │   见 infrastructure/nginx-seckill.conf.example
    ↓
【Spring Cloud Gateway】HMAC Token 验签、路由、Gateway Sentinel（§二、§三）
    │   见 gateway/ 包 + gateway/application-gateway.yml.example
    ↓
【seckill-service Pod】Pod Sentinel 预热排队 → Caffeine → Redis → MQ（§三.3、§四、§五）
    │   见 api/SeckillController.java
    ↓
【Redis / RocketMQ / MySQL】
```

## Gateway 核心设计与配置

本仓库包含网关层（Spring Cloud Gateway）的核心防刷和安全逻辑：

| 网关组件 | 对应文件 | 设计目的 |
| --- | --- | --- |
| **HMAC Token 验签 Filter** | `gateway/SeckillTokenGlobalFilter.java` | 实现防刷与接口防篡改校验（博文 §二） |
| **动态路由定义说明** | `gateway/GatewayRouteDefinitionsNotes.java` | 规避客户端长链接对网关的影响（博文 §二、§五.1） |
| **Gateway Sentinel 限流** | `gateway/GatewaySentinelConfigNotes.java` | 集群层入口限流防压垮配置（博文 §三） |
| **Gateway 配置文件** | `gateway/application-gateway.yml.example` | 生产级网关路由、限流及安全过滤链配置模板 |

---

## 生产环境的简化与缺失部分（架构骨架说明）

为了实现本地 **零依赖快速拉起与运行**，本示例代码对部分分布式中间件和外围系统进行了模拟与简化。如果您需要部署至生产环境，需要针对以下缺失部分进行完善：

1. **网关层（Spring Cloud Gateway）的独立部署**：
   - 本项目为了方便演示，将 Gateway 相关代码与业务逻辑放在了同一个 pom 依赖中。在实际生产中，网关应该作为一个**独立微服务 Pod 集群**部署在最前端。
2. **RocketMQ（消息队列层）真实接入**：
   - 本项目通过 `OrderMessageConsumer` 和 `OrderMessageProducer` 利用本地 JVM 的阻塞队列（`BlockingQueue`）模拟了消息队列的异步发单。
   - 真实的分布式削峰需接入 RocketMQ 集群。高可靠的本地消息表及 Dead Letter 补偿设计思想已在 `mq/DeadLetterCompensationNotes.java` 中以注释和伪代码详细表达。
3. **数据库连接与配置**：
   - 示例中使用了单库单表 PostgreSQL 进行持久化。在高并发秒杀场景下，建议使用**分库分表**或物理隔离的秒杀库，防止抢购流量压垮核心业务主库。
4. **Sentinel 规则与 Dashboard 接入**：
   - 代码提供了 `@SentinelResource("seckillBuy")` 的预热排队规则（在 `config/SentinelConfigNotes.java` 中），但未配置真实的 Sentinel 控制台。生产环境需接入 Dashboard 以动态调整限流阈值。

---

## 启动与运行指南

### 1. 准备工作

在本地运行该项目前，请确保您的开发环境满足以下要求：
- **JDK 17** 或更高版本
- **Maven 3.8+**
- **Docker**（用于快速拉起数据库和缓存服务）

### 2. 启动基础依赖服务（Redis & PostgreSQL）

项目需要 **Redis 7** 与 **PostgreSQL 14+**。您可以通过以下 Docker 命令在本地一键拉起这些依赖：

```bash
# 启动 Redis
docker run -d --name seckill-redis -p 6379:6379 redis:7

# 启动 PostgreSQL（并自动创建 seckill 数据库）
docker run -d --name seckill-postgres -p 5432:5432 -e POSTGRES_DB=seckill -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres postgres:15
```

> [!TIP]
> 启动 PostgreSQL 后，请确保您的数据库连接地址为 `jdbc:postgresql://localhost:5432/seckill`，用户名/密码为 `postgres/postgres`。如果需要修改，可前往 `src/main/resources/application.yml` 进行配置调整。

### 3. 构建与运行项目

在项目根目录（`examples/seckill-demo`）下执行以下 Maven 命令编译并启动服务：

```bash
mvn spring-boot:run
```

或者使用特定的 Demo Profile（支持 CLI 简化输出和 5 秒超时自动取消）：
```bash
mvn spring-boot:run -Dspring-boot.run.profiles=demo
```

IDE 直接运行 `SeckillApplication.main()`。

### 本地压测（`SeckillPressureTestRunner`）

在 `application.yml` 中设置 `seckill.demo.pressure-test: true`（默认已开启），启动后会自动跑多阶段场景脚本：首波并发抢票、支付/取消竞态、Outbox 卡住重试、孤儿 Pending 对账、本地售罄缓存验证、第二波回补抢购，以及终态库存自洽审计。失败时抛出 `AssertionError`。

需要 PostgreSQL（`jdbc:postgresql://localhost:5432/seckill`）与 Redis 同时可用。

**并发倍数**：`SeckillPressureTestRunner.CONCURRENCY_SCALE`（当前 **100**）× 基线（首波 340、第二波 100）。100 倍时首波 34,000 线程，建议 `-Xmx8g` 且 Hikari `maximum-pool-size: 300`。

**多 Pod 验证**：

- 8081/8082：`pressure-test=false`、`auto-seed=false`
- 8080：`pressure-test=true` 跑全链路脚本（单 JVM 进程内调用）
- 脚本完成后，用 Admin API seed 库存，对三端口轮询 `POST /api/buy` 做 HTTP 分布式抢票
- **不可**多实例同时 `pressure-test=true`（会互相清库/清 Redis）

实测：50 票 / 300 HTTP 并发 → QUEUING=50（8080:17、8081:17、8082:16），remain=0，无超卖。详见架构文 §11.6–§11.7。

## Redis `pending:*` 生命周期（设计说明，非 Bug）

`pending:{orderNo}` 在 Lua 预扣成功时写入，承载**预扣瞬间快照**（分片、价格、观演人等），并配合 `passenger:{ticketId}:{passengerId}` 实现一人一票。

| 事件 | `pending:*` 是否删除 | 说明 |
| --- | --- | --- |
| 预扣成功 | 创建 | 库存已从 `remain`/分片扣减 |
| **支付成功**（`markPaid`） | **保留至 TTL（86400s）** | **有意设计**：DB `PAID` 为权威成交态；pending 仅作预扣凭证与幂等重入，不参与库存计数 |
| 超时取消 / 回补（`restore.lua`） | 删除 | 同时 INCR 分片与 remain，`cancel_done` 保证幂等 |

因此，终态看到「DB 已 PAID 100 单 + Redis 仍有 100 个 `pending:*`」是**正常现象**，不代表少卖或重复占库存。

**库存守恒公式**（对账 / 压测终态审计均按此口径）：

```text
已支付 (PAID) 订单数 + Redis 全局 remain + 仍为 UNPAID 的 pending 数 = 物理总库存
```

- 已 PAID 的 pending **不计入**第三项（对账任务对「DB 已有订单」的 pending 直接跳过，见 `StockReconcileJob`）。
- 仅「DB 无订单且无 outbox / outbox 已派发」的 pending 会被当作孤儿回补库存。

生产环境若希望支付后立刻清理 pending，可在 `markPaid` 成功后异步 DEL；示例代码为简化对账与幂等演示，选择 TTL 自然过期。

## 在秒杀博文中浏览

博文 [01 - 如何设计一个绝不超卖的秒杀系统？](/post/high-concurrency-ticket-system) 附录已嵌入交互代码浏览器，可直接点选左侧文件查看源码。构建时 `examples/` 会同步到 `public/examples/` 供前端加载。
