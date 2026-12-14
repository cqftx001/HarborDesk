# 货柜摘要与 Redis 缓存

在「货柜台账」点柜号旁的「摘要」，工作台才发起一次 `GET /api/shipments/{id}/summary`。关闭后重新打开可重读。点击柜号仍打开完整详情。历史、邮件、交接、待办和写操作沿用数据库查询。

## 接口约定

登录后按运输编号查询。不存在的记录返回 404，不缓存空结果。同一柜号可以有多次航程，各自使用独立的运输编号。

```json
{
  "shipmentId": "SHIP001",
  "container": "ABCD1234567",
  "customer": "ABC Logistics",
  "terminal": "W182",
  "eta": "2026-12-20",
  "receiptDate": "2026-12-22",
  "confirmationState": "PENDING",
  "revision": 5
}
```

- `receiptDate` 是收货日。只有 `CONFIRMED` 表示客户已确认，`PENDING` 是拟定日期。没有有效确认时这两个字段均为 `null`。当前业务没有独立的提柜日。
- 一条 SQL 用 `shipment.id` 左连接未作废的 `confirmation`，从确认记录取收货日，避免把运输单上保留的旧日期展示给客户。确认本身可单独变化，所以不能用 `revision` 判断确认是否仍有效。
- 主动刷新每次调用 `PortLookup`，AI 关闭时仍取表格中的日期。版本冲突时保留人工修改。无新 ETA 的查询沿用原有规则，保留上次记录的 ETA，更新查询状态和版本。
- 改码头使用 `PUT /api/shipments/{id}/terminal`，请求示例为 `{"terminal":"T718","eta":"2026-12-21","revision":5}`。要求同时提供新码头的 ETA，锁行校验版本后作废旧安排、关闭旧待办并递增版本，旧版本返回 409。表格中的码头由 OP 维护，需要与新码头一致。导入遇到不匹配仍会拒绝覆盖。

## 缓存和故障边界

`StringRedisTemplate` 在 `harbordesk:shipment:summary:{shipmentId}` 存储 JSON。命中不续期。未命中时查库并回填，读取异常时直接查库，回填失败仍返回查库结果。事务内读取直接走数据库，避免回填尚未提交的数据。鉴权使用独立的 Redis 会话校验，整个 Redis 实例不可用时，受保护请求可能在鉴权阶段失败。

| 配置项 | 默认值 | 用途 |
| --- | --- | --- |
| `desk.shipment-cache.enabled` | `true` | 开关摘要缓存的读写与失效，压测时使用独立测试数据 |
| `desk.shipment-cache.ttl` | `30m` | 基础有效期 |
| `desk.shipment-cache.jitter` | `5m` | 每次回填额外增加 0 至 5 分钟，均匀随机 |
| `desk.shipment-cache.second-delete-delay` | `1s` | 第二次删除及失败重试的间隔 |

人工或自动修改 ETA、查询版本变化、改码头、新建或改期通知、人工或回信确认、整封通知作废都会按运输编号发布变更事件。事务回滚不触发删除。提交后先删除一次，再由 Spring 调度器异步删除一次。首删失败由第二次删除重试，第二次失败再重试一次，每次失败都记日志。

延迟删除只能降低旧值回填的风险。回填晚于第二次删除、进程重启丢失调度任务或 Redis 持续故障时，旧值可能保留至过期。关闭缓存期间也暂停失效，重新开启前应让旧键过期或清理对应摘要键。发信、确认等操作始终读取数据库。

## 本机实测

Java 21、PostgreSQL 18.3、Redis 8.6.2，均在同一台 Apple Silicon 机器上。每组启动独立应用，使用相同的 8 个并发客户端、24 个热点运输编号。预热 2,000 次后只清理本轮摘要键，再发出 10,000 个带登录令牌的 HTTP 请求。每个编号由固定线程访问，包含首次冷读。接口计时包含鉴权和响应传输，未包含登录。数据库次数取自 `pg_stat_statements` 中摘要 SQL 的调用增量。每次未命中只查一次，因此用请求量减查询次数计算命中数。

| 缓存 | 第 1 轮 P95 | 第 2 轮 P95 | 第 3 轮 P95 | P95 中位数 | 各轮摘要 SQL | 各轮命中率 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 关 | 1.307 ms | 1.265 ms | 0.941 ms | 1.265 ms | 10,000 | — |
| 开 | 0.928 ms | 1.210 ms | 1.027 ms | 1.027 ms | 24 | 99.76% |

第二轮先开后关，其余先关后开。三轮都减少了摘要 SQL，但第三轮开缓存稍慢。数据只代表本机热点读负载，无法据此保证线上延迟收益。

### 旧值回填

每组 100 个独立运输单。先读出旧快照，更新 ETA 并提交，首次删除后再模拟慢读线程将旧 JSON 写回 Redis。回填延迟为 10、30、…、190 毫秒，每档 10 个。单删对照组通过 Mapper 更新后只执行一次 DEL，双删组调用实际的业务服务。待所有回填和延迟删除完成后统计旧版本键。

| 策略 | 旧值残留 |
| --- | ---: |
| 单删 | 每轮 100/100 |
| 双删，间隔 100 ms | 50/100 |
| 双删，间隔 1 s | 三轮均为 0/100 |

所有样本都刻意制造了旧值回填，残留比例只描述这种时序下的结果。保留 1 秒默认值，实际部署可按慢查询到缓存写入之间的耗时重新测量。

## 复现

`mvn test` 默认使用 H2 和模拟 Redis 覆盖业务流程及故障。对照测试会建表、创建演示账号、写入模拟运输单和旧缓存，只在专用的空 PostgreSQL 和 Redis 上运行。PostgreSQL 需预加载 `pg_stat_statements`，并在测试库执行 `CREATE EXTENSION pg_stat_statements`。准备好 `DB_PASSWORD` 环境变量后，按实际端口和账号修改以下示例。

```sh
for cache in false true; do
  mvn test -Dtest=ShipmentCacheBenchTest -Dsummary.bench=true \
    -Dbench.cache="$cache" -Dbench.redis=16487 \
    -Dbench.db=jdbc:postgresql://127.0.0.1:55487/summarybench -Dbench.user=desk
done
```

查看 `SUMMARY` 和 `STALE` 输出。比较较短的删除间隔时，在开启缓存的命令中增加 `-Ddesk.shipment-cache.second-delete-delay=100ms`。可指定 `-Dtest=ShipmentCacheBenchTest#staleFill` 单独运行并发回填实验。
