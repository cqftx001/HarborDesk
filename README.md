# HarborDesk · 货柜跟踪与客户确认

面向物流运营人员的 Java 21 / Spring Boot 模块化单体。一个运输编号对应一个柜的一次运输，一封通知可以询问多个柜，每个柜单独确认。React 工作台随应用一起提供。项目采用虚构的本地演示资料。

## 在本机演示

需要 Java 21 或更高版本、Maven、redis-server 和 redis-cli。首次 Maven 构建需要下载依赖。前端发布文件已随项目提供。

```sh
./demo.sh
```

打开 <http://127.0.0.1:8096>。OP 使用 `operator` 或 `operator2`，主管使用 `manager`，初始演示密码均为 `HarborDemo123`。演示脚本建立独立的本机 Redis，默认端口 16386；退出时关闭。业务记录保存在工作目录下的 `data/`。本地邮件箱记录发送快照，演示提醒时间为两分钟。工作台右上方显示当前使用真实模型还是样例规则。外部邮件默认关闭。

### 演示一票改期，其他两票保持原安排

1. 进入「表格导入」，加载四条样例并建单。前三个柜有 ETA，第四个缺 ETA。批次逐行更新。相同的运输编号再次导入会核对现有单据。
2. 在「货柜台账」勾选前三个柜，选择不早于 ETA 的收货日期，生成同一客户的一封通知。「邮件与回信」显示发信快照和投递状态。
3. 打开已发通知，填入唯一邮件 Message-ID 和回信。离线规则仅接受下方格式，日期替换成步骤 2 的实际收货日。开启模型后可以使用自然语言。
   
   ```text
   DEMO0000001: 确认 2027-01-15
   DEMO0000002: 确认 2027-01-15
   DEMO0000003: 待确认
   ```

4. 前两个柜分别确认，第三个到期只创建一条待办。负责人可查看回信、记录人工核对依据，或写说明交接给另一个 OP。主管页显示全组当前积压及超时数。
5. 把第二个柜的 ETA 调整到原收货日之后。系统标明冲突，保留旧确认与发信记录。单独为这一柜生成新安排；重新导入发给旧通知的回信，新安排仍待确认。

## 业务边界

| 功能 | 首版约定 |
| --- | --- |
| 建单与查询 | OP 预览和选择表格行，后台按行查询。运输编号由表格提供并保持稳定。柜号、码头、客户及收件人首次建单后固定；重复导入时发现这些字段变化会提示核对。不同运输要使用不同编号。 |
| 计划变更 | 比较日粒度 ETA 和收货日。新的 ETA 晚于已通知收货日时，使该柜的旧请求失效并要求重排。其他柜的已发送安排保持有效。 |
| 回信 | OP 选择原通知、录入发件人、Message-ID 和正文。程序基于该通知的候选柜识别回信；人工录入发件人属于 OP 核对流程。尚未接入邮箱自动收件或邮件身份验证。 |
| Agent | Spring AI 识别明确确认、仍待确认和需复核，并选择依据句编号，由后端取回原文。后端核对原通知、候选 ID、原文证据与请求状态，按柜落库。模型异常、歧义或证据缺失进入复核。 |
| 跟进与交接 | 发信后才计时。人工确认和到期消费共享数据库行锁，待办有唯一约束。交接转移已有待办，保留操作人和交接说明。 |
| 权限与简报 | 同组成员共享台账，个人待办按负责人过滤。Manager 专属接口实时统计每位负责人的待确认和超时数。 |
| 首版范围 | 客户确认的是收货安排。到港信息不是码头放行证明。报价、计费、报关、订舱、司机调度和码头预约属于后续独立业务。 |

## 实现与取舍

- **PostgreSQL + Spring JDBC + Flyway** 管理业务记录；认证复用 CampusHub 的 JPA 会话实现。演示使用 H2 文件数据库。导入批次、货柜跟踪单、通知、逐柜确认项、回信、待办和交接记录分别存储。邮件记录保存发送当时的码头、ETA 和收货日。
- **Redis** 保存当前有效的 access-token 会话，配合一次性刷新令牌、PostgreSQL 哈希记录、重放吊销、登录失败限流；浏览器端使用内存 access token、HttpOnly refresh cookie 和多标签页刷新协调。另用三分钟缓存减少对相同运输、柜号、码头的重复查询。
- **RabbitMQ** 配置开启后，发送消费者领取数据库待发通知，成功后投递固定 TTL 消息，过期经死信交换机转到跟进队列。定时扫描补偿漏投和漏提醒。SMTP 结果不确定、或任务长时间停在发送中时转入核实，由 OP 检查已发送邮件后决定重排。演示默认用同一业务处理逻辑的本地扫描路径。
- **Google Sheet** 是输入和共享展示面，PostgreSQL 是确认与跟进的权威记录。输入页建议保护运输编号。系统每分钟检查并更新独占的状态页，可手动触发同步。
- **Spring AI + 可选 MCP** 接 OpenAI-compatible 服务。模型需要补充指代时，只能请求一次只读查询。后端绑定工作表并过滤到原通知内的运输编号、柜号和客户；实时表格补充的指代须由 OP 核实。模型无法写入 Sheet、发送邮件或任意指定查表范围。

## 接入本地服务和外部数据

使用 PostgreSQL、Redis 和 RabbitMQ 时，可启动仓库的三项配套服务，再运行应用：

```sh
docker compose up -d
DATABASE_URL=jdbc:postgresql://localhost:15436/harbordesk DB_USER=harbordesk DB_PASSWORD=harbordesk-local \
REDIS_PORT=16386 ENABLE_MQ=true AMQP_URL=amqp://harbor:harbor-local@localhost:15686 \
FOLLOWUP_DELAY=PT2M mvn spring-boot:run
```

| 接入 | 配置与契约 |
| --- | --- |
| Google Sheets | 设置 `GOOGLE_SHEET_ID` 和有相应文件权限的 `GOOGLE_ACCESS_TOKEN`。创建 `Cargo`、`DeskStatus` 两页。Cargo 的 A:H 列依次为稳定运输编号、柜号、客户、邮箱、FIRMS Code、ISO 日期 ETA、可选客户别称、可选负责人账号。负责人为空时由建单人负责。第一行为表头。DeskStatus 为系统独占输出页。令牌到期后需更新配置重启。 |
| 码头动态 | `TRACKING_ENDPOINT` 配置为获准使用的查询适配服务。后端按 GET 请求传入 container 和 terminal，接收 `{"found":true,"eta":"2027-01-15"}`。found=false 为无此柜，found=true 且 ETA 缺失为缺 ETA；连接失败可重跑该行。当前没有随项目提供 ITS/PCT 专有网站采集器。 |
| 邮件发送 | 启用 `ENABLE_SMTP=true` 后会向表中收件人真实发送。配置 SMTP_HOST、SMTP_PORT、SMTP_USER、SMTP_PASSWORD、MAIL_FROM；默认要求 STARTTLS。人工核实投递结果后可在通知列表处理。 |
| 模型 | `ENABLE_AI=true AI_BASE_URL=http://localhost:11434 AI_MODEL=qwen2.5:14b ./demo.sh`，需要本机已有 Ollama 服务及对应模型。其他兼容接口再设 AI_API_KEY。默认离线样例规则可重复演示，不能据此计算模型准确率。 |
| MCP 查询 | 额外设置 `GOOGLE_MCP_READ_TOKEN` 和 GOOGLE_SHEET_ID。此令牌需要已启用 Google Sheets MCP 的 OAuth 配置和只读授权。仅调用官方 `get_values`。支持接入配置，实际使用需要测试表及授权。 |
| 账号 | DESK_DEMO=false 时要求设置 OP_PASSWORD、MANAGER_PASSWORD、JWT_SECRET（Base64 至少 32 字节密钥）；密码用于首次创建账号。HTTPS 部署时启用 REFRESH_COOKIE_SECURE。演示数据库和演示密码仅供本机使用。 |

## 验证与入口

```sh
mvn test
mvn package
cd web && npm ci && npm run build
```

源码入口位于 `src/main/java/io/harbordesk`。Operations 处理建单、通知、改期、确认；Replies 和 SheetContext 处理回信与只读查表；Dispatch 处理异步投递和超时；Batches 和 SheetGateway 处理批次和表格；DeskApi 提供工作台接口。前端源文件位于 `web/`。OperationsTest 覆盖逐柜确认、重复回信、旧版本回信、部分确认、并发到期和批次幂等。

真实数据接入前，请用脱敏回信单独评估误确认率。默认演示未访问用户的 Google Drive，未发送外部邮件。

### 本次首版联调结果

6 个业务回归测试全部通过。另用独立 PostgreSQL、Redis 和 RabbitMQ，通过 HTTP 接口和本地 Ollama 的 qwen2.5:14b 处理虚构客户回信。三个柜中两柜确认、一柜待确认，重复导入同封回信结果一致；禁用快速扫表后仍能收到到期提醒。改期后旧回复未确认新安排，交接后的主管统计与逐柜记录一致。这个样例验证功能连通性，尚未形成模型准确率或节省工时的统计数据。

Google Sheets 读写、官方 MCP 和 SMTP 已提供接入配置，仍需用获准的测试账号、表格和邮箱进行外部联调。Google MCP 只读工具契约见 [get_values 官方说明](https://developers.google.com/workspace/sheets/api/reference/mcp/tools_list/get_values)。

### 员工自助注册与 RBAC

登录页选择「员工自助注册」。注册服务固定授予普通员工角色（数据库代码 USER，界面显示 OP）；Manager 由部署时预置。Spring Security 在服务端按 MANAGER > USER 的层级授权。两类角色均可执行台账、建单、通知和交接等员工操作，主管简报接口仅对 Manager 开放。

本地演示（DESK_DEMO=true 且 ENABLE_SMTP=false）允许注册后直接登录，邮箱保持未验证。其他模式需要可用的 SMTP。验证邮件使用 EMAIL_VERIFICATION_URL 指定的工作台首页生成链接；用户打开链接并确认后即可登录。账号登录、刷新轮换和登出沿用原有会话流程。

前端位于 `web/`。后端启动后，可在该目录执行 `npm ci` 和 `npm run dev` 独立预览；Vite 将 `/api` 代理到本机 8096。登录与注册界面位于 `web/AuthPage.jsx`。
