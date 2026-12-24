# sword-shield-web

Java 17 + Spring Boot 3.2 微服务示例工程：对外使用 Spring Cloud Gateway 统一暴露 HTTP API（`/api/**`），对内服务间调用使用 Dubbo RPC。配套 Vue 3 + Vite 前端，并内置 `docker-compose.yml` 一键拉起基础设施（MySQL/Redis/Nacos/RocketMQ/MinIO）；可观测链路（Prometheus/Grafana、Jaeger/OTel、ELK 等）见 `docker-compose.full.yml`，同时提供 K8s/Helm 交付示例。

## 目录
- [架构概览](#架构概览)
- [项目亮点](#项目亮点)
- [技术栈](#技术栈)
- [模块与接口前缀](#模块与接口前缀)
- [快速开始（本地开发）](#快速开始本地开发)
- [业务示例：海报异步任务（RocketMQ）](#业务示例海报异步任务rocketmq)
- [可观测（Observability）](#可观测observability)
- [部署（Docker / K8s / Helm）](#部署docker--k8s--helm)
- [配置与约定](#配置与约定)
- [排错（Troubleshooting）](#排错troubleshooting)

## 架构概览
核心约束：**客户端只认 HTTP**，**服务间只用 Dubbo**（网关仅做 HTTP/路由/鉴权/治理，不参与 Dubbo）。

```mermaid
flowchart LR
  UI[Web UI / Client] -->|HTTP /api/*| GW[Gateway<br/>Spring Cloud Gateway]

  GW -->|lb://| USER[sword-shield-user]
  GW -->|lb://| ACT[sword-shield-activity]
  GW -->|lb://| CNT[sword-shield-content]
  GW -->|lb://| INT[sword-shield-interaction]
  GW -->|lb://| FILE[sword-shield-file]
  GW -->|lb://| ADM[sword-shield-admin]
  GW -->|lb://| AI[sword-shield-ai]
  GW -->|lb://| PAY[sword-shield-payment]

  RPC[(Dubbo RPC)]
  USER -.-> RPC
  ACT -.-> RPC
  CNT -.-> RPC
  INT -.-> RPC
  FILE -.-> RPC
  ADM -.-> RPC

  subgraph Infra[Infrastructure]
    NACOS[(Nacos)]
    MYSQL[(MySQL)]
    MINIO[(MinIO)]
    MQ[(RocketMQ)]
    REDIS[(Redis)]
    OBS[(Prometheus / Grafana / Jaeger / ELK)]
  end

  GW --- NACOS
  USER --- NACOS
  ACT --- NACOS
  CNT --- NACOS
  INT --- NACOS
  FILE --- NACOS
  ADM --- NACOS

  USER --- MYSQL
  ACT --- MYSQL
  CNT --- MYSQL
  INT --- MYSQL
  ADM --- MYSQL
  FILE --- MINIO
  CNT --- MQ
  USER --- REDIS
  ACT --- REDIS
  CNT --- REDIS

  GW --- OBS
  USER --- OBS
  ACT --- OBS
  CNT --- OBS
  INT --- OBS
  FILE --- OBS
  ADM --- OBS
```

说明：
- **对外统一入口**：Gateway 通过 `lb://` 发现并路由到各服务（Nacos Discovery）。
- **对内 RPC 隔离**：Dubbo 注册到 Nacos 的独立 group（默认 `DUBBO_GROUP`），避免网关将 Dubbo 实例当作 HTTP 实例误路由。
- **共享配置**：公共配置集中在 `sword-shield-common/src/main/resources/{common.yml,observability.yml,dubbo.yml,logback-spring.xml}`，各服务通过 `spring.config.import` 引入，保证配置一致性。

## 项目亮点
- **网关统一入口（WebFlux）**：统一鉴权、路由、限流与错误模型；聚合 Swagger UI（`/swagger-ui.html`）对外提供单入口文档。
- **HTTP 与 RPC 清晰分层**：客户端只走 HTTP；服务间 Dubbo RPC；减少内部协议外泄，边界更清楚。
- **注册发现与治理闭环**：Nacos 负责注册发现（可选配置中心）；Sentinel 支持网关/服务的限流与熔断，规则可持久化到 Nacos 并热更新。
- **Dubbo 防误路由最佳实践**：Dubbo 使用独立 `application.name` + 独立 Nacos group；并提供 `traceContextFilter` 统一透传链路上下文。
- **统一安全入口**：Gateway 集成 Spring Security（OAuth2 Resource Server）校验 JWT；内部服务只关注业务与鉴权信息透传。
- **Redis 缓存与登录保护**：内容/活动读多写少接口走 Redis 缓存；登录支持失败次数锁定与按 IP/账号限速，缓解撞库/爆破。
- **异步任务与幂等**：内容服务将“海报生成 + 上传”异步化（RocketMQ），具备削峰、失败重试与消费幂等（状态原子迁移）。
- **对象存储能力**：MinIO 集成 + 预签名 URL，覆盖上传与访问的常见场景。
- **可观测一键就绪**：Actuator + Micrometer 指标；Prometheus/Grafana；OTLP 链路追踪（Jaeger）；Logstash→Elasticsearch→Kibana 日志链路；并提供 Micrometer/Javaagent 双模式避免“双重埋点”。
- **交付友好**：各服务提供 Dockerfile（多阶段缓存构建）、`docker-compose.min.yml`（基础设施）、`docker-compose.yml`（基础设施 + 可观测链路）、`k8s/` 清单与 `helm/` Chart；探针使用标准 `liveness/readiness`，便于集群运行。
- **前端工程化**：Vue 3 + Vite + TypeScript + Element Plus + Axios + Vue Router，前后端分离开发。

## 技术栈
### 后端
- Java 17、Spring Boot 3.2（父 POM：`3.2.5`）
- Spring Cloud 2023（父 POM：`2023.0.3`）+ Spring Cloud Gateway（WebFlux）
- Dubbo 3（父 POM：`3.2.9`）+ Nacos Registry
- Spring Data JPA（Hibernate）+ MySQL
- Spring Security（OAuth2 Resource Server）+ JWT（JJWT）
- springdoc-openapi（服务端 OpenAPI + 网关聚合 Swagger UI）
- Spring Cloud Alibaba：Nacos（注册发现/可选配置中心）、Sentinel（限流/熔断/规则持久化）

### 前端
- Vue 3 + Vite + TypeScript + Element Plus + Axios + Vue Router

### 可观测与基础设施（本仓库 `docker-compose` 提供）
- Prometheus + Grafana
- OpenTelemetry（Micrometer OTLP 或 Javaagent）+ Jaeger
- Elasticsearch + Logstash + Kibana（ELK）
- RocketMQ、MinIO、Nacos、MySQL、Redis（缓存/登录保护）

## 模块与接口前缀
| 模块 | 端口 | 网关路由前缀 | 说明 |
|---|---:|---|---|
| `sword-shield-gateway` | 8080 | `/api/**` | 统一入口：鉴权/路由/治理/聚合文档 |
| `sword-shield-user` | 8101 | `/api/user/**` | 用户、登录、注册 |
| `sword-shield-activity` | 8102 | `/api/activity/**` | 活动相关 |
| `sword-shield-content` | 8103 | `/api/content/**` | 内容、海报任务等 |
| `sword-shield-interaction` | 8104 | `/api/interaction/**` | 评论、点赞等 |
| `sword-shield-file` | 8105 | `/api/file/**` | 文件/对象存储（MinIO） |
| `sword-shield-admin` | 8106 | `/api/admin/**` | 管理端接口 |
| `sword-shield-ai` | 8107 | `/api/ai/**` | 大会智能助手（大模型/离线规则引擎） |
| `sword-shield-payment` | 8108 | `/api/payment/**` | 在线支付（商品/订单/回调/对账） |
| `sword-shield-api` | - | - | DTO/RPC 接口定义（Jar，无独立端口） |
| `sword-shield-common` | - | - | 公共工具/异常/配置资源（Jar，无独立端口） |

## 快速开始（本地开发）
### 0) 依赖环境
- JDK 17、Maven 3.9+
- Node.js 18+（仅前端）
- Docker + Docker Compose（推荐：一键启动依赖与可观测）

### 1) 启动基础设施（推荐）
在仓库根目录执行：
```sh
docker-compose -f docker-compose.min.yml up -d
```

如需同时拉起可观测链路（Prometheus/Grafana、Jaeger、ELK、Sentinel Dashboard、RocketMQ Dashboard 等）：
```sh
docker-compose up -d
```

常用地址：
- 网关聚合 Swagger UI：`http://localhost:8080/swagger-ui.html`
- Nacos：`http://127.0.0.1:8848/nacos`
- MinIO Console：`http://localhost:9001/browser`（`admin/admin123456`）
- RocketMQ Dashboard（仅 `docker-compose.yml`）：`http://localhost:8081`（`rocketmq/1234567`）
- Sentinel Dashboard（仅 `docker-compose.yml`）：`http://localhost:8858`（`sentinel/sentinel`）
- Jaeger（仅 `docker-compose.yml`）：`http://localhost:16686`
- Prometheus（仅 `docker-compose.yml`）：`http://localhost:9090`
- Grafana（仅 `docker-compose.yml`）：`http://localhost:3000`（`admin/admin`，已预置 Prometheus 数据源）
- Kibana（仅 `docker-compose.yml`）：`http://127.0.0.1:5601`

数据库默认值：
- MySQL：`root/123456`，DB：`sword_shield`，端口 `13306`

### 2) 启动后端服务
建议方式：
- 在 IDE 分别运行各模块的 `main`（或使用 `spring-boot:run`）。
- 启动顺序建议：先 `docker-compose` → 再启动业务服务 → 最后启动网关（网关依赖服务注册信息进行路由）。

命令行方式（多终端分别执行）：
```sh
mvn -pl sword-shield-user -am spring-boot:run -DskipTests
mvn -pl sword-shield-activity -am spring-boot:run -DskipTests
mvn -pl sword-shield-content -am spring-boot:run -DskipTests
mvn -pl sword-shield-interaction -am spring-boot:run -DskipTests
mvn -pl sword-shield-file -am spring-boot:run -DskipTests
mvn -pl sword-shield-admin -am spring-boot:run -DskipTests
mvn -pl sword-shield-ai -am spring-boot:run -DskipTests
mvn -pl sword-shield-payment -am spring-boot:run -DskipTests
mvn -pl sword-shield-gateway -am spring-boot:run -DskipTests
```

### 3) 运行前端（`sword-shield-web-ui`）
```sh
cd sword-shield-web-ui
npm install
npm run dev
```

## 业务示例：海报异步任务（RocketMQ）
内容服务把“海报生成 + 上传”做成异步任务，避免请求线程长时间阻塞，同时具备削峰/失败重试能力。

### 调用流程
1) 创建任务：`POST /api/content/poster`（form：`title`、`subtitle`）→ 返回 `jobId`  
2) 轮询查询：`GET /api/content/poster/jobs/{jobId}` → 返回 `status` 与 `url`（成功时）

### 任务状态
- `PENDING`：任务已创建，等待投递/消费
- `PROCESSING`：已开始生成与上传
- `SUCCESS`：生成上传成功，返回 `url`
- `FAILED`：失败（返回 `errorMessage`）

### 投递重试与幂等（设计要点）
- **客户端重试（Producer）**：RocketMQ 客户端发送超时/失败会自动重试，可用 `POSTER_MQ_SEND_TIMEOUT_MS` / `POSTER_MQ_SEND_RETRY_TIMES` 调整。
- **业务重试（项目补充）**：当投递失败（如 `RemotingTimeoutException`）时，任务不会立刻失败，而是记录投递次数并按退避策略重投，直到成功或超过上限（`POSTER_MQ_DISPATCH_MAX_ATTEMPTS` 等）。
- **消费幂等**：重复消息不会导致重复执行（任务状态原子迁移 `PENDING -> PROCESSING`）。
- **可观测**：任务查询接口会返回 `dispatchAttempts`、`dispatchLastError`、`dispatchNextRetryAt` 辅助定位问题。

## AI 助手与在线支付

### AI 助手（`sword-shield-ai`，8107）
- 公开接口：`/api/ai/**`（游客可用；登录后自动记录 `X-User-Id`）。
- 默认使用**离线规则引擎**，无网络/无 Key 也能回答日程、报名、资料、购票等问题。
- 配置真实大模型（OpenAI 兼容协议，DeepSeek/通义/本地 vLLM 均可）：

```sh
export AI_ENABLED=true
export AI_API_KEY=sk-xxx
export AI_BASE_URL=https://api.deepseek.com
export AI_MODEL=deepseek-chat
```

- 调用失败自动降级到规则引擎；问答流水写入 `ai_chat_log`，可按问题/模型/耗时做运营分析。
- AI 服务通过 `ACTIVITY_SERVICE_URL`（默认 `http://localhost:8102`）拉取实时日程，作为轻量 RAG 上下文。

### 在线支付（`sword-shield-payment`，8108）
- 商品列表公开：`GET /api/payment/products`；下单/支付/订单查询需登录；对账接口在 `/api/payment/admin/statistics`（网关强制 ADMIN）。
- 订单状态机：`CREATED → PAID`；回调幂等，重复回调不会重复扣库存。
- 演示环境为**模拟支付**，不产生真实扣款；接支付宝/微信时替换回调验签即可。
- 手工建表与演示商品：`db/ai_payment.sql`（服务启动时 JPA 也会自动建表）。

### 文件存储本地模式
没有 MinIO 时：

```sh
export MINIO_ENABLED=false
export FILE_LOCAL_DIR=./uploads
```

上传落本地磁盘，下载地址为 `/api/file/raw?objectName=...`；有 MinIO 时保持 `MINIO_ENABLED=true` 使用预签名 URL。

## 可观测（Observability）
### 指标（Prometheus / Grafana）
- 采集端点：各服务 `GET /actuator/prometheus`
- Grafana 常用看板：Spring Boot 3 Micrometer `10280`、JVM `4701`、Gateway `12900`

### 链路追踪（Jaeger / OTLP）
默认使用 W3C `traceparent` 传播（并保留 `X-Trace-Id` 作为兼容/排障头）。

两种模式（二选一）：
- **Micrometer Tracing（默认）**：通过 `OTLP_TRACING_ENDPOINT` 上报 OTLP traces；开关：`MANAGEMENT_TRACING_ENABLED=true|false`
- **OpenTelemetry Javaagent**：使用 `otel/opentelemetry-javaagent.jar` 或 `scripts/run-with-otel-agent.sh` 启动；建议将 `MANAGEMENT_TRACING_ENABLED=false` 避免双重埋点

示例（用 Javaagent 启动某个服务）：
```sh
./scripts/run-with-otel-agent.sh sword-shield-user
```
更多说明见：`otel/README.md`

### 日志（ELK）
- 通过 `LogstashTcpSocketAppender` 将日志发送到 Logstash
- 目的地址：`LOGSTASH_DESTINATION=host:port`（默认 `localhost:15000`；K8s 默认 `logstash:5000`）

## 部署（Docker / K8s / Helm）
- Docker 镜像构建：
  - 单服务示例（注意 build context 必须是仓库根目录）：`docker build -f sword-shield-user/Dockerfile -t sword-shield-user:dev .`
  - 批量构建：`./scripts/build_all.sh`
- K8s 本地 Kind 环境与说明：`k8s/README-kind.md`
- Helm Chart：`helm/sword-shield`
  - tracing 模式开关：`helm/sword-shield/values.yaml` 的 `observability.tracing.mode`（`micrometer` / `agent`）

## 配置与约定
### 健康检查与指标
- 基本：`/actuator/health`、`/actuator/info`、`/actuator/prometheus`
- K8s 探针：`/actuator/health/liveness`、`/actuator/health/readiness`
- 网关额外：`/actuator/gateway/routes`

### HTTP 接口和生成类型

- 现行[浏览器契约](openapi/openapi.yaml)和[网关内部契约](openapi/internal.yaml)分别维护。在 sword-shield-web-ui 运行 npm ci 和 npm run generate:api。生成文件 src/generated/openapi.ts 仅包含浏览器接口，随契约一起提交。
- 成功直接返回业务对象或集合。没有内容时返回 204。文件和预签名地址使用二进制或文本。失败按实际 HTTP 状态返回 `application/json` 极简 `ApiErrorResponse`（`{ code, message, traceId, errors? }`），使用 `ErrorCode` 枚举名判断原因，`message` 供展示，`errors` 为扁平字段映射。响应头 `X-Trace-Id` 用于关联请求日志。
- 用户登录 POST /api/user/auth/login，注册 POST /api/user/auth/register。响应包含 accessToken 和 user。管理员登录及 me 返回 csrfToken 和 admin，退出成功无正文。Gateway 按原始 HTTP 方法调用 /internal/admin/auth/verify。
- 内部 verify 的 500/503 保留原状态，网关用本地安全提示生成响应。未单独处理的 MySQL/Redis 异常由 Identity 返回 500。无实例返回 503、连接失败或身份响应畸形返回 502、三秒超时返回 504，均终止业务转发。
- 当前已完成阶段 6。用户 AT 使用 RS256，前端仍暂用 localStorage；注册、登录建立刷新会话，刷新使用正式轮换与弱网恢复逻辑，退出撤销会话并清 Cookie。阶段 7 完成前端自动刷新。

### 时间与序列化
- 默认时区：`APP_TIME_ZONE`（默认 `Asia/Shanghai`）
- Jackson：默认输出 ISO-8601 字符串（非时间戳），前端使用 `new Date(isoString)` 解析即可

### Sentinel 规则持久化（Nacos）
- Flow 规则存于 Nacos，Group=`SENTINEL_GROUP`，Data ID=`<spring.application.name>-sentinel-flow`
- 示例：`sword-shield-gateway-sentinel-flow`（格式 `json`）
- 典型规则 JSON：
  ```json
  [{
    "resource": "/api/user/**",
    "limitApp": "default",
    "grade": 1,
    "count": 50,
    "strategy": 0,
    "controlBehavior": 0
  }]
  ```

### 常用环境变量（速查）
- MySQL：`MYSQL_URL` / `MYSQL_USERNAME` / `MYSQL_PASSWORD`
- Nacos：`NACOS_SERVER_ADDR` / `NACOS_CONFIG_ENABLED`
- Redis：`REDIS_URL` / `REDIS_TIMEOUT`
- Sentinel：`SENTINEL_DASHBOARD` / `SENTINEL_GROUP_ID`
- JWT（Identity）：`JWT_PRIVATE_KEY_LOCATION` 和 `JWT_PUBLIC_KEY_LOCATION`；Gateway 只配置 `JWT_PUBLIC_KEY_LOCATION`。
- Tracing：`MANAGEMENT_TRACING_ENABLED` / `TRACING_SAMPLING_PROBABILITY` / `OTLP_TRACING_ENDPOINT`
- Dubbo：`DUBBO_PORT` / `DUBBO_NACOS_GROUP` / `DUBBO_REGISTRY_ADDRESS` / `DUBBO_CONFIG_CENTER_ADDRESS` / `DUBBO_METADATA_REPORT_ADDRESS`
- RocketMQ（海报任务）：`ROCKETMQ_NAME_SERVER` / `POSTER_MQ_ENABLED` / `POSTER_MQ_TOPIC` / `POSTER_PRESIGN_EXPIRE_SECONDS`
- 登录保护（认证服务）：`LOGIN_RATE_LIMIT_IP_PER_MIN` / `LOGIN_LOCK_USER_MAX_FAILURES` / `LOGIN_LOCK_USER_WINDOW_SECONDS` / `LOGIN_LOCK_USER_LOCK_SECONDS`
- 浏览器写请求来源白名单（网关）：`GATEWAY_ALLOWED_ORIGINS`，填写公开站点的完整 Origin，以逗号分隔。前端 Nginx 为外部入口，网关与认证服务仅在集群内暴露。Nginx 覆盖 X-Forwarded-For，认证服务使用 Tomcat 原生转发头解析。

### 用户端 JWT 密钥配置

在增强版项目目录生成一对 RSA 2048 位密钥（`.keys/` 已由 Git 忽略）：

```bash
mkdir .keys
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out .keys/jwt-private.pem
openssl pkey -in .keys/jwt-private.pem -pubout -out .keys/jwt-public.pem
```

Identity 读私钥（PKCS#8）和公钥，Gateway 只读同一公钥（X.509）。默认读取当前工作目录下的 `.keys/jwt-private.pem`、`.keys/jwt-public.pem`，不同工作目录或容器中可分别通过环境变量配置绝对 `file:` 路径。私钥仅部署到 Identity，密钥文件需在重启时保持一致；替换密钥会使旧 AT 失效。

用户 AT 的签发有效期为十分钟，网关使用 Spring Security 默认 60 秒时间容忍。JWT 校验失败统一返回 `401 ACCESS_TOKEN_INVALID`；后续阶段 7 据此刷新和重发一次。旧的业务服务身份读取与海报内部签发逻辑将在阶段 8 清理。

### 用户端刷新会话配置

RT 由独立随机 sid 与秘密组成，Redis 仅保存完整 RT 的 SHA-256 摘要以及用户 ID、当前凭证创建时间、绝对到期时间。登录或注册成功后下发七天有效的 HttpOnly Cookie，绝对期限三十天。退出通过 Cookie 核对归属后原子撤销对应会话。HTTPS 默认开启 `Secure`，本地 HTTP 开发启动 Identity 时设置 `REFRESH_COOKIE_SECURE=false`。刷新通过 HMAC 确定性派生后继 RT，十秒恢复窗口、二十秒最小轮换间隔，历史摘要保留七天且不超过绝对期限。Identity 启动时须配置独立的 `REFRESH_HMAC_KEY`（32 字节安全随机数的 Base64 编码），所有实例和重启保持一致。可以使用 `openssl rand -base64 32` 生成；密钥不提交仓库。

## 登录保护与刷新会话测试

`LoginSecurityRedisTest` 使用真实 Redis 验证计数、过期和账号锁定。准备一个独立的本地测试 Redis（例如端口 16380），执行：

```powershell
mvn -pl sword-shield-identity -am test "-Dlogin.test.redis.port=16380"
```

未提供测试 Redis 端口时，Maven 跳过该项集成测试。

`AdminSessionHttpTest` 使用真实 HTTP、Redis 与 MySQL 验证管理员会话，需准备独立测试库 `sword_shield` 和独立 Redis。例如：

```powershell
mvn -pl sword-shield-identity -am test "-Dlogin.test.redis.port=16380" "-Dsession.test.mysql.port=13307" "-Dsession.test.mysql.password=测试数据库密码"
```

未提供测试 MySQL 端口时跳过管理员会话集成测试。

## 排错（Troubleshooting）
### Nacos 未发现实例 / 网关路由 404
- 确认 Nacos 已启动：`http://localhost:8848/nacos/v1/console/health/liveness`
- 查看实例：`curl "http://localhost:8848/nacos/v1/ns/instance/list?serviceName=sword-shield-user"`
- 如果未看到实例：先启动/重启对应服务；再确认网关配置的 `lb://<service-name>` 与 `spring.application.name` 一致

### RocketMQ Dashboard 连接异常 / 磁盘阈值
本仓库的 `docker-compose.yml` 通过让 Dashboard 共享 Broker 的网络命名空间，解决 “broker 注册为 127.0.0.1 导致 dashboard 连接到自己” 的常见问题。

<details>
<summary>RocketMQ 常见坑（本地开发）</summary>

- 如果 RocketMQ 客户端运行在其它容器/其它机器上，需要将 `ROCKETMQ_BROKER_IP1` 设为宿主机可达 IP。
- 如果看到 `CODE: 14 service not available now ... disk is full`：
  - 先清理磁盘，或
  - 临时提高阈值：`ROCKETMQ_DISK_MAX_USED_SPACE_RATIO=98`、`ROCKETMQ_DISK_SPACE_WARNING_LEVEL_RATIO=98`、`ROCKETMQ_DISK_SPACE_CLEAN_FORCIBLY_RATIO=97`
- RocketMQ store 默认使用 Docker volume（`rocketmq_store`），避免 bind-mount 到宿主机时磁盘占用过高触发阈值。
</details>

### 链路 trace 重复 / trace 不一致
- 如果使用 Javaagent：建议 `MANAGEMENT_TRACING_ENABLED=false`（脚本 `scripts/run-with-otel-agent.sh` 默认会设置）避免双重埋点


## 阶段 8 的服务入口与海报表

浏览器只访问 Nginx 或 Gateway。Identity 的内部验权、各业务服务 HTTP 端口、Dubbo 和 Nacos 放在受信网络内。宿主机启动 Java 服务时，Compose 不会替 Java 进程限制 TCP 访问范围，应通过宿主机防火墙限制业务端口。容器部署时同样只发布对外入口；业务 HTTP 和 Dubbo 不映射公网端口。仓库里仍引用旧管理模块的 K8s 和 Helm 样例需要按当前服务清单核对后再使用。

新建开发数据库时，使用 db/sword_shield.sql 中的 owner_user_id 定义。已经有旧版 poster_job.subject 的开发库，先确认旧任务数据如何处理再调整表结构。应用不会读取两套列，也不会自动删除已有表或任务。
