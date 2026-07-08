# 秒杀系统代码示例代码（Spring Boot）

对应博文：[01 - 如何设计一个绝不超卖的秒杀系统？](/post/high-concurrency-ticket-system)

基于 **Spring Boot 3.3 + Redisson** 的可运行 Web 服务，保留博文全链路注释源码。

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
| 5 | `token/SeckillTokenService.java` | §二 HMAC |
| 6 | `cache/SoldOutLocalCache.java` | §四.1 |
| 7 | `stock/*` + `lua/deduct.lua` | §四.2/§四.3/§四.4 |
| 8 | `mq/*` + `mq/DeadLetterCompensationNotes.java` | §五、§六.2 |
| 9 | `order/*` | §五.3、§六 |
| 10 | `reconcile/StockReconcileJob.java` | §七.2 |
| 11 | `infrastructure/MonitoringNotes.java` | §七.1 |

带 `*Notes` 后缀的文件为博文对照注释，不参与 Spring 组件扫描；同名无后缀类为实际 REST 实现。

## 本地运行

### 前置：Redis

```bash
docker run -d -p 6379:6379 --name seckill-redis redis:7
cd examples/seckill-demo
mvn spring-boot:run
```

服务默认监听 <http://localhost:8080>。

### HTTP 接口

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/health` | 健康检查（含 Redis 探测） |
| GET | `/api/time` | 服务器时间同步（§二） |
| GET | `/api/token?userId=&ticketId=` | Demo 用 HMAC Token 生成 |
| POST | `/api/buy` | 抢票主流程（§四/§五） |
| GET | `/api/order/stream?requestId=` | SSE 出票推送（§五.1） |
| POST | `/api/payment/callback` | 支付回调示例代码 |
| POST | `/api/admin/tickets/{id}/seed` | 初始化场次库存（需 `X-Admin-Key`） |
| POST | `/api/admin/tickets/{id}/snapshot` | 查询 Redis 库存快照（需 `X-Admin-Key`） |

管理接口请求头：`X-Admin-Key: <seckill.security.admin-api-key>`

Gateway 验签通过后应下传 `X-Gateway-Attestation`（HMAC 内网凭证），详见 `security/GatewayAttestationService.java`。

### 调用示例

```bash
curl "http://localhost:8080/api/token?userId=10001&ticketId=10086"

curl -X POST http://localhost:8080/api/buy \
  -H "Content-Type: application/json" \
  -H "X-Gateway-Attestation: <gatewayAttestation from /api/token>" \
  -d '{"orderNo":"ORD-001","userId":10001,"ticketId":10086,"passengerId":20001,"token":"<token>"}'
```

启动时会按 `application.yml` 自动写入 Demo 场次（ticket `10086`，库存 100）。

环境变量：`REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD`（可选）。

### Demo Profile（CLI 时序 + 5 秒超时取消）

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
