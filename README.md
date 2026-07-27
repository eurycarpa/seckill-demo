# 秒杀系统代码示例（Spring Boot）

对应博文：[如何设计一个绝不超卖的秒杀系统？](http://blog.heidong.icu/#/post/high-concurrency-ticket-system)

基于 **Spring Boot 3.3 + Redisson** 的可运行 Web 服务，保留博文全链路注释源码。

---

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

## Sentinel 在哪？（两层，不重复）

| 位置 | 文件 | 作用 |
| --- | --- | --- |
| **Gateway** | `gateway/GatewaySentinelConfigNotes.java` | 路由级入口限流，挡集群整体过载，通常快速失败 |
| **Pod** | `config/SentinelConfigNotes.java` | `@SentinelResource("seckillBuy")` 预热排队，应对 GC 冷启动（§三.3 重点） |

中间还有 **Nginx limit_req**（不是 Sentinel）：单 IP 防刷（§三.2）。

## Gateway 里应该有什么？

| 组件 | 文件 | 博文 |
| --- | --- | --- |
| HMAC Token 验签 Filter | `gateway/SeckillTokenGlobalFilter.java` | §二 |
| 路由定义说明 | `gateway/GatewayRouteDefinitionsNotes.java` | §二、§五.1 |
| Gateway Sentinel | `gateway/GatewaySentinelConfigNotes.java` | §三 |
| application.yml 示例 | `gateway/application-gateway.yml.example` | 全文 |

## Pod 内业务示例代码

| 顺序 | 文件 | 章节 |
| --- | --- | --- |
| 0 | `SeckillApplication.java` | Spring Boot 入口 |
| 1 | `api/SeckillController.java` | §四/§五 核心漏斗 |
| 2 | `api/SseStreamController.java` | §五.1 SSE |
| 3 | `api/TimeSyncController.java` | §二 倒计时 |
| 4 | `api/PaymentCallbackController.java` | §四.4、§五.3 |
| 4b | `api/OrderStatusController.java` | 开发计划阶段 3 快照轮询 |
| 5 | `token/SeckillTokenService.java` | §二 HMAC |
| 6 | `cache/SoldOutLocalCache.java` | §四.1 |
| 7 | `stock/*` + `lua/deduct.lua` | §four.2/§four.3/§four.4 |
| 8 | `mq/*` + `mq/DeadLetterCompensationNotes.java` | §五、§六.2 |
| 9 | `order/*` | §五.3、§六 |
| 10 | `reconcile/StockReconcileJob.java` | §七.2 |
| 11 | `infrastructure/MonitoringNotes.java` | §七.1 |
| 12 | `architecture/DevelopmentPlanMappingNotes.java` | [开发计划博文](../../public/posts/开发计划/ticket-system-architecture-plan.md) |
| 13 | `coupon/*` + `payment/*` + `point/*` | 开发计划阶段 2~4 |
| 14 | `mq/StockHalfMessageCoordinator.java` | 开发计划阶段 2 半消息语义 |

## 与《分布式资金与购票业务系统架构开发计划》对照

单进程内用包名模拟微服务边界（生产可拆独立应用 + Nacos + RocketMQ 集群）：

| 计划阶段 | 示例包 / 类 | 说明 |
| --- | --- | --- |
| 1 网关 | `gateway/*`、`security/GatewayAttestationService` | 独立 Gateway 见 `gateway/` 示例配置 |
| 2 预扣 + 半消息 | `stock/*`、`lua/deduct.lua`（可选 `couponId`）、`mq/StockHalfMessageCoordinator` | `seckill.mq.use-half-message` 默认开启 |
| 3 创单 + TCC + 快照 | `order/OrderSnapshotService`、`coupon/CouponTccService`、`GET /api/order/status/{orderNo}` | 轮询只读 Redis，不打 MySQL |
| 4 支付 + 积分 | `payment/PaymentService`、`point/PointGrantService` | `lock:pay:serial` + `uk_pay_serial` |
| 5 对账 | `reconcile/PaymentReconcileJob`、`StockReconcileJob` | T+1 单边账自愈为模拟标记 |

购票时可传可选字段 `couponId`（Demo 默认券 `9001`，初始化见 `TicketStockInitializer.seedDemoCoupon`）。

带 `*Notes` 后缀的文件为博文对照注释，不参与 Spring 组件扫描；同名无后缀类为实际 REST 实现。

---

## 本地零依赖简化与设计模拟说明

为了使项目能够在本地 **零依赖快速拉起与运行**，本示例代码对分布式微服务架构中的部分中间件和外围系统进行了模拟与简化。如果您计划将本系统部署至生产环境，需要针对以下 *示例代码中未实际接入/写死的部分* 进行完善：

### 1. 网关层（Spring Cloud Gateway）

* **示例代码中未实际接入部分**：本项目为一个单体 Spring Boot 应用，未引入 Spring Cloud Gateway 框架的 runtime 依赖，亦没有独立部署网关服务。

* **代码中的设计与模拟**：

  * **网关配置模板**：在根目录 [gateway/application-gateway.yml.example](gateway/application-gateway.yml.example) 中提供了生产级网关路由、限流及安全过滤链的配置示例。

  * **网关核心逻辑说明**：在 [SeckillTokenGlobalFilter.java](src/main/java/com/blog/seckill/demo/gateway/SeckillTokenGlobalFilter.java)、[GatewayRouteDefinitionsNotes.java](src/main/java/com/blog/seckill/demo/gateway/GatewayRouteDefinitionsNotes.java) 和 [GatewaySentinelConfigNotes.java](src/main/java/com/blog/seckill/demo/gateway/GatewaySentinelConfigNotes.java) 中，用 Java 注释和伪代码说明了 HMAC 验签、限流及 SSE 路由的特殊配置。

  * **安全闭环校验**：Pod 层在 [GatewayAttestationInterceptor.java](src/main/java/com/blog/seckill/demo/security/GatewayAttestationInterceptor.java) 拦截器中，对请求的 `X-Gateway-Attestation` 进行解密验签，强校验当前请求是否确实来自受信任网关的验签下传。

### 2. 消息队列层（RocketMQ）

* **示例代码中未实际接入部分**：项目本身没有集成或连接真实的 Apache RocketMQ 物理集群。

* **代码中的设计与模拟**：

  * **本地内存模拟**：本项目通过 `java.util.concurrent.BlockingQueue` 本地阻塞队列替代了真实的消息队列，并在 [OrderMessageProducer.java](src/main/java/com/blog/seckill/demo/mq/OrderMessageProducer.java) 与 [OrderMessageConsumer.java](src/main/java/com/blog/seckill/demo/mq/OrderMessageConsumer.java) 中完成了生产/消费端逻辑，模拟了异步下单削峰。

  * **死信/延迟补偿伪代码**：在 [DeadLetterCompensationNotes.java](src/main/java/com/blog/seckill/demo/mq/DeadLetterCompensationNotes.java) 中使用注释与伪代码形式详细阐述了高可靠的分布式本地消息表、Outbox 补偿发送和延迟队列对账处理逻辑。

### 3. Sentinel 熔断限流 Dashboard

* **示例代码中未实际接入部分**：未配置或接入真实的 Sentinel Dashboard 后台控制中心。

* **代码中的设计与模拟**：

  * **Pod 层单机限流规则**：在 [SentinelConfigNotes.java](src/main/java/com/blog/seckill/demo/config/SentinelConfigNotes.java) 中，用 Java 注释展示了如何在单机中应用 `@SentinelResource("seckillBuy")` 流控和预热排队规则（应对 GC 冷启动问题）。

### 4. 数据库持久化

* **示例代码中未实际接入部分**：为简化本地运行，示例采用单实例 PostgreSQL 数据库。

* **实际生产设计**：在高并发大流量秒杀场景下，必须将秒杀业务库进行 **物理隔离**，或使用 **分库分表** 中间件（如 ShardingSphere），避免瞬间创单写流量压垮系统的核心主库。

---

## 启动与运行指令

### 1. 环境准备

本地运行此项目前，请确保您的电脑已安装并配置好：

* **JDK 17** 或更高版本
* **Maven 3.8+**
* **Docker**（用于一键启动 Redis 缓存与 PostgreSQL 数据库）

### 2. 启动基础依赖（Docker 启动命令）

项目需要使用 **Redis 7** 与 **PostgreSQL 15**。请打开命令行运行以下命令启动容器：

```bash
# 1. 启动 Redis
docker run -d --name seckill-redis -p 6379:6379 redis:7

# 2. 启动 PostgreSQL（并自动创建名为 seckill 的数据库）
docker run -d --name seckill-postgres -p 5432:5432 -e POSTGRES_DB=seckill -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD=postgres postgres:15
```

> [!IMPORTANT]
> 容器启动后，默认的数据库连接配置为：`jdbc:postgresql://localhost:5432/seckill`，用户名 `postgres`，密码 `postgres`。
> 若要修改连接信息，请在 [application.yml](src/main/resources/application.yml) 中调整。

### 3. 运行本地项目与一键自动化压测

项目提供了自带 of 全链路多场景对账压测任务（`SeckillPressureTestRunner`），它将在项目启动后自动运行，模拟高并发下的秒杀生命周期。

#### 方式 A：在命令行中启动并压测

进入 `examples/seckill-demo` 目录，执行以下 Maven 命令编译并运行项目（激活 `demo` Profile）：

```bash
# 进入示例代码根目录
cd examples/seckill-demo

# 激活 demo profile 编译并运行
mvn spring-boot:run -Dspring-boot.run.profiles=demo
```

#### 方式 B：在 IDE 中启动

1. 在 IDE 中导入 `examples/seckill-demo` Maven 项目。
2. 打开 `src/main/resources/application.yml`，确保将 `seckill.demo.pressure-test` 设置为 `true`。
3. 运行主启动类：`com.blog.seckill.demo.SeckillApplication`。

---

## 本地全链路压测说明（`SeckillPressureTestRunner`）

压测程序模拟了一次秒杀的**完整生命周期与核心边缘竞态**，测试场景分为五个阶段：

1. **第一波并发抢票**：
   * 模拟高并发抢票（默认并发倍数 `CONCURRENCY_SCALE = 100`，发起数万并发线程）。
   * 测试**一人一票防刷**（拦截重复观演人购票）。
   * **测试改价保护**（拦截携带旧价格版本的下单请求）。
2. **支付与取消极致竞态**：
   * 划分订单，一组直接极速模拟支付，一组不支付触发超时取消。
   * 特设**竞态组**：同一瞬间对同一订单并发发起 `markPaid`（模拟用户支付成功回调）与 `handleTimeout`（模拟系统超时取消），验证状态的原子性互斥与库存回补正确性。
3. **Outbox 卡住重试与孤儿 Pending 对账补偿**：
   * 阶段 3.1：模拟 Outbox 队列卡住的异常，触发对账任务 `StockReconcileJob` 自动重试并最终创单。
   * 阶段 3.2：模拟 Redis 预扣了库存生成 `pending` 记录但 Pod 宕机导致未生成订单（孤儿 Pending），验证对账任务自动识别并回补 Redis 库存。
4. **本地售罄缓存清除验证**：
   * 模拟超时取消回补库存后，自动清除 Caffeine 本地售罄缓存，使后续请求可重新购票。
5. **第二波并发抢票**：
   * 并发抢购因超时取消回补的剩余库存，直至库存售罄。
6. **自洽对账审计（终极核对）**：
   * 最终执行对账公式审计核对：
     $$\text{已支付 (PAID) 订单数} + \text{Redis 全局 remain} + \text{仍为 UNPAID 的 pending 数} = \text{物理总库存 (100)}$$
   * 校验通过将打印结论：`[对账] 🎉 终极核对结论：【成功】。在改价拦截、一人一票、支付回调 HTTP、支付/取消瞬间极致竞态、Outbox 卡住重试、孤儿 Pending 自动对账回补、本地售罄缓存清除等全链复杂场景下，最终订单数据与 Redis 库存实现完美自洽，未发生任何超卖或少卖！`

---

## Redis `pending:*` 生命周期设计说明

`pending:{orderNo}` 在 Lua 预扣成功时写入，承载**预扣瞬间快照**（分片、价格、观演人等），并配合 `passenger:{ticketId}:{passengerId}` 实现一人一票。

| 事件 | `pending:*` 是否删除 | 说明 |
| --- | --- | --- |
| 预扣成功 | 创建 | 库存已从 `remain`/分片扣减 |
| **支付成功**（`markPaid`） | **保留至 TTL（86400s）** | **有意设计**：DB `PAID` 为权威成交态；pending 仅作预扣凭证与幂等重入，不参与库存计数 |
| 超时取消 / 回补（`restore.lua`） | 删除 | 同时 INCR 分片与 remain，`cancel_done` 保证幂等 |

> [!NOTE]
> 因此，终态看到「DB 已 PAID 100 单 + Redis 仍有 100 个 `pending:*`」是**正常现象**，不代表重复占库存或未核销。
> 终极对账审计对「DB 已支付的订单」的 pending 键直接跳过；仅对「DB 中不存在订单」的孤儿 pending 进行清理与库存回补。

---

## 在秒杀博文中浏览

博文 [如何设计一个绝不超卖的秒杀系统？](http://blog.heidong.icu/#/post/high-concurrency-ticket-system) 附录已嵌入交互代码浏览器，可直接点选左侧文件查看源码。构建时 `examples/` 会同步到 `public/examples/` 供前端加载。
