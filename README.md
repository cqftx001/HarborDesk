# HarborDesk · 货柜到港确认工作台

给物流运营（OP）用的后端项目：OP 在 Google Sheet 里维护货柜，AI 到码头网页查 ETA 并填回表格；临近到港时自动发邮件请客户确认收货日期，超时没确认的在表格里标红，交给 OP。Java 21 / Spring Boot 3 单体应用，自带 React 工作台。演示数据均为虚构。

```mermaid
flowchart LR
  A[OP 维护表格] --> B[AI 操作码头网页<br/>Playwright MCP]
  B -->|回填 ETA<br/>Sheets MCP| A
  B --> C{3 天内到港}
  C -->|同客户一封| D[发信队列<br/>RabbitMQ]
  D --> E[延迟队列 24 小时]
  D --> F{客户回信}
  F -->|规则或 AI 识别| G[已确认]
  F -->|改期或不明确| H[待核实]
  E -->|过期进死信交换机<br/>仍未确认| I[超时未确认<br/>柜号标红]
```

## 模块

| 包 | 内容 |
| --- | --- |
| `auth` | 注册、登录、JWT、Redis 在线会话、refresh token 轮换、登录限流、Manager/OP 角色 |
| `shipment` | 未完成货柜、历史查询（游标分页）、改 ETA、交接 |
| `notice` | 临近到港自动通知、逐柜确认、发信状态机、RabbitMQ 延迟提醒 |
| `reply` | 回信识别（离线规则 / Spring AI）与幂等登记 |
| `task` | 待办、主管积压统计 |
| `importing` | 表格读写与状态回填、AI 查询 ETA、批次处理 |
| `desk` | 当前用户信息、演示账号初始化 |

业务模块按 Controller → Service → Mapper 分层，数据访问用 MyBatis（简单语句用注解，动态 SQL 和公共片段放 `resources/mapper/*.xml`）；登录模块 `auth` 用 Spring Data JPA。表结构由 Flyway 管理。

## 技术要点

- **登录鉴权**：access token 为 JWT，同时登记在 Redis，登出或令牌泄露时立即失效；refresh token 存在 HttpOnly cookie，每次刷新都轮换，旧 token 被重放时吊销整个会话；按账号和 IP 限制失败次数；Spring Security 角色层级 MANAGER > USER。
- **并发与幂等**：人工确认与超时提醒都先 `select … for update` 锁同一条确认记录，待办表有 `(confirmation_id, kind)` 唯一约束，因此不会重复建待办；回信以邮件 Message-ID 去重，同一封重复导入结果一致；导入批次号同样幂等。
- **改期**：ETA 晚于已通知的收货日时，只让该柜的旧确认失效（SUPERSEDED），同一封邮件中的其他柜不受影响，历史记录保留。邮件还在排队时 ETA 变了，这封旧正文会作废并按新日期重写，不会发给客户。
- **一封回信，逐柜处理**：客户回「A 可以，B 改到 22 号」时，A 确认，B 进人工核对，没提到的 C 继续等待；回信里有「其他」「都」这类泛指时，C 也转人工。已在人工核对的柜不再重复生成超时待办。
- **AI 查 ETA**：每个码头的查询方式、版式和日期写法都不同，所以由模型操作网页，而不是每家写一套脚本。程序打开页面；模型只能输入、点击、下拉选择，最多 8 轮，看不到其他网站；查到后用 `fill_eta` 写表，这个工具只能写当前这一个柜的 ETA。
- **表格与数据库**：OP 维护柜号、客户等列，系统只写 ETA 和状态两列，一列只有一个写入方。系统每 15 秒比较表格和数据库，只写不一致的行，所以写表失败或被手改，下一轮会自动纠正。
- **延迟提醒**：发信成功后投递一条带 TTL 的消息，过期经死信交换机进入提醒队列；到期仍未确认的柜，状态变为「超时未确认」并生成待办。
- **消息不丢**：通知先落库再投递，broker 确认入队后才记为已投递；扫描只补发没确认的，或确认 5 分钟后仍未处理的。消费失败重试 3 次，仍失败进失败队列。连不上邮件服务器说明邮件肯定没发出，程序按 1、5、15、40 分钟重试，第 5 次仍失败转人工；其他发送错误说明服务器可能已收下，进入 VERIFY 状态由人核实，不自动重发，核实人、依据和时间都会记录。
- **AI 只给建议**：模型只返回候选编号、依据句编号和客户提议的新日期，后端取回原文并核对状态后才落库；多柜通知的证据句必须点名该柜，改期、指代不清、疑似指令注入都进入「回信核对」页，由 OP 采纳或驳回。实测数据见 `docs/measurements.md`。

## 运行

需要 Java 21+、Maven、redis-server。

```sh
./demo.sh            # 启动本地 Redis（16386）和应用，打开 http://127.0.0.1:8096
mvn test             # 业务流程与权限测试
cd web && npm ci && npm run build   # 重新构建前端
```

演示账号：`operator`、`operator2`（OP），`manager`（主管），密码 `HarborDemo123`。演示流程：在「货柜表格」选中没有 ETA 的柜并查询 → 3 天内到港的柜约 1 分钟内自动发出通知 → 在「邮件与回信」录入回信（离线规则格式如下，日期以邮件为准）→ 没回的柜 2 分钟后标红。

```text
DEMO0000001: 确认 2027-01-15
DEMO0000002: 确认 2027-01-15
DEMO0000003: 改到 2027-01-18
DEMO0000004: 待确认
```

PostgreSQL、Redis、RabbitMQ 可用 `docker compose up -d` 启动，再用 `DATABASE_URL`、`ENABLE_MQ=true`、`AMQP_URL` 等环境变量接入。`ENABLE_SMTP=true` 会真实发信。

**AI**：默认关闭，此时直接采用表格里已填的 ETA。查询网页需要 Node、Chrome 和 `cd web && npm ci`，模型要支持工具调用，例如：

```sh
ENABLE_AI=true AI_BASE_URL=https://dashscope.aliyuncs.com/compatible-mode AI_API_KEY=... AI_MODEL=qwen-plus ./demo.sh
```

三个码头页面（`/ports/w182.html`、`y309.html`、`t718.html`）是写死的演示数据，日期随当天变化。

**Google Sheet**：不配置时用内置的示例表。接真实表格需设置 `GOOGLE_SHEET_ID` 和 `GOOGLE_ACCESS_TOKEN`（OAuth 令牌，需要 `spreadsheets` 权限，约 1 小时过期）。工作表名为 `Cargo`，第 1 行是表头，A–I 列依次是：运输编号、柜号、客户、邮箱、码头、ETA、别名、负责人、状态；ETA 列设为纯文本。标红用表格自带的条件格式：范围 `B2:B`，自定义公式 `=$I2="超时未确认"`，文字设为红色。
