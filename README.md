# HarborDesk · 货柜到港确认工作台

给物流运营（OP）用的后端项目：导入货柜表，查询到港 ETA，给客户发一封确认收货日期的邮件，再按柜登记客户回信；超时没回的自动生成待办，主管看全组积压。Java 21 / Spring Boot 3 单体应用，自带 React 工作台。演示数据均为虚构。

```mermaid
flowchart LR
  A[表格导入] --> B[查询 ETA<br/>Redis 缓存]
  B --> C[货柜台账]
  C --> D[生成通知<br/>同客户多柜一封]
  D --> E[发信<br/>RabbitMQ]
  E --> F{客户回信}
  F -->|规则或 AI 识别| G[逐柜确认]
  F -->|证据不足| H[人工复核待办]
  E -->|TTL 到期未回| I[超时待办]
  C -->|ETA 晚于收货日| J[旧安排失效，重新通知]
```

## 模块

| 包 | 内容 |
| --- | --- |
| `auth` | 注册、登录、JWT、Redis 在线会话、refresh token 轮换、登录限流、Manager/OP 角色 |
| `shipment` | 未完成货柜、历史查询（游标分页）、改 ETA、交接 |
| `notice` | 通知与逐柜确认、发信状态机、RabbitMQ 延迟提醒 |
| `reply` | 回信识别（离线规则 / Spring AI）与幂等登记 |
| `task` | 待办、主管积压统计 |
| `importing` | 批次导入、Google Sheet 读写、ETA 查询适配 |
| `desk` | 当前用户信息、演示账号初始化 |

业务模块按 Controller → Service → Mapper 分层，数据访问用 MyBatis（简单语句用注解，动态 SQL 和公共片段放 `resources/mapper/*.xml`）；登录模块 `auth` 用 Spring Data JPA。表结构由 Flyway 管理。

## 技术要点

- **登录鉴权**：access token 为 JWT，同时登记在 Redis，登出或令牌泄露时立即失效；refresh token 存在 HttpOnly cookie，每次刷新都轮换，旧 token 被重放时吊销整个会话；按账号和 IP 限制失败次数；Spring Security 角色层级 MANAGER > USER。
- **并发与幂等**：人工确认与超时提醒都先 `select … for update` 锁同一条确认记录，待办表有 `(confirmation_id, kind)` 唯一约束，因此不会重复建待办；回信以邮件 Message-ID 去重，同一封重复导入结果一致；导入批次号同样幂等。
- **改期**：ETA 晚于已通知的收货日时，只让该柜的旧确认失效（SUPERSEDED），同一封邮件中的其他柜不受影响，历史记录保留。
- **延迟提醒**：发信成功后投递一条带 TTL 的消息，过期经死信交换机进入提醒队列；定时扫描兜底，数据库是唯一的事实来源。SMTP 结果不确定时进入 VERIFY 状态，由人工核实，避免重复发信。
- **AI 只给建议**：模型只返回候选编号、依据句编号和客户提议的新日期，后端取回原文并核对状态后才落库；多柜通知的证据句必须点名该柜，改期、指代不清、疑似指令注入都进入「回信核对」页，由 OP 采纳或驳回。实测数据见 `docs/measurements.md`。

## 运行

需要 Java 21+、Maven、redis-server。

```sh
./demo.sh            # 启动本地 Redis（16386）和应用，打开 http://127.0.0.1:8096
mvn test             # 业务流程与权限测试
cd web && npm ci && npm run build   # 重新构建前端
```

演示账号：`operator`、`operator2`（OP），`manager`（主管），密码 `HarborDemo123`。演示流程：表格导入 → 勾选前三个柜生成通知 → 在「邮件与回信」录入回信（离线规则格式如下）→ 修改一个柜的 ETA 观察失效与重排。

```text
DEMO0000001: 确认 2027-01-15
DEMO0000002: 确认 2027-01-15
DEMO0000003: 待确认
```

PostgreSQL、Redis、RabbitMQ 可用 `docker compose up -d` 启动，再用 `DATABASE_URL`、`ENABLE_MQ=true`、`AMQP_URL` 等环境变量接入。`ENABLE_AI=true AI_MODEL=qwen2.5:14b` 接本地 Ollama；`ENABLE_SMTP=true` 会真实发信。Google Sheet、码头 ETA 查询（`TRACKING_ENDPOINT`）和 Sheets MCP 只预留了接口，演示时使用模拟数据。
