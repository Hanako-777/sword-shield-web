# 当前生效的异常与契约状态（以此为准，旧文档中的 ProblemDetail / Response 壳已废除）

- **对外 HTTP**：成功直接返裸 DTO / 201 / 204；失败返真实 4xx/5xx + `application/json` 极简 `ApiErrorResponse`（`{ code, message, traceId, errors? }`，响应头带 `X-Trace-Id`），禁止再使用 `ProblemDetail` 或 `application/problem+json`。
- **表单校验**：返 `400 VALIDATION_FAILED`，顶层 `message` 放第一条提示，`errors` 为扁平 `Map<String, String>`；禁止再引入 `FieldIssue` 或 `REQUIRED/INVALID` 分类。
- **错误码准入**：只弹提示的一律复用通用大类码（如 409 `CONFLICT`、422 `UNPROCESSABLE_ENTITY`），只有程序要写 `if` 分支才新增专属码。
- **内部 Dubbo RPC**：统一返 `RpcResult<T>`（`sword-shield-api`），由 `RpcExceptionFilter` 自动收口，消费方用 `RpcResults.unwrap/checkError` 拆箱。
- **核心入口**：契约以 `openapi/openapi.yaml`、`openapi/internal.yaml` 为唯一真源；后端公共异常在 `sword-shield-common`（`ApiErrorResponse`、`ErrorCode`、`BusinessException`、`GlobalExceptionHandler`、`ServletApiErrorAttributes`），网关在 `GatewayErrorWebExceptionHandler`，前端在 `sword-shield-web-ui/src/http.ts`。
- **禁止模仿旧写法**：现有业务 Service 里残留的旧 `BAD_REQUEST` 写法均属历史遗留，新增或改写业务时不得模仿。

# 前端最小新规范约定（`sword-shield-web-ui`，新增与重构模块必须遵守）

- **目录与分层**：新业务统一放在 `src/features/<domain>/`（就近放 `types.ts`、`api.ts`、组件和页面）；页面禁止直接拼接 URL 调用 Axios，请求统一收口在模块 `api.ts`；导入项目内部模块优先使用 `@/*` 路径别名；公共纯工具放 `src/utils/`（日期展示统一用 `@/utils/date`，显式按 `Asia/Shanghai` 格式化）。
- **契约与类型门禁**：开启 `strict`，禁止新增 `any`（不确定类型用 `unknown` 收窄），类型导入用 `import type`；对外业务 ID 一律用 `string`、字段 `lowerCamelCase`、枚举大写、时间使用带时区的 ISO 8601；已进入 OpenAPI 的接口直接消费 `@/generated/openapi`，原型期自建的 `types.ts` 保持同一命名与形状方便无缝切换；提交前必须通过 `npm run typecheck`（`vue-tsc --noEmit`）和 `npm run build`。
- **统一错误与 Mock 边界**：Axios 和原生 `fetch`（如 SSE）统一使用 `@/http` 的 `ApiError` 与 `toApiError`，错误体严格遵循 `{ code, message, traceId, errors? }`；5xx 报错保留并透出 `traceId`，400 `VALIDATION_FAILED` 按需回填 `errors` 到表单字段；业务代码禁止出现 `if (mock)` 分支，Mock 一律放在构建/开发中间件层。
- **鉴权解耦**：新增组件与模块禁止直接读取 `localStorage.getItem('token')`，统一通过 `@/api` 的 `getAccessToken()` / `isUserLoggedIn()`（或外部注入）获取登录态，避免阻碍登录阶段 7 迁移。
- **Vue 3.5 与安全红线**：统一 `<script setup lang="ts">`，Props / Emits 使用纯 TS 短元组声明，双向绑定优先 `defineModel()`；`v-for` 必须使用稳定业务 ID 作为 `:key`；详情页必须 `watch(() => route.params.id)`；禁止裸 `v-html`（富文本/Markdown 必须消毒或安全渲染）；样式统一 `<style scoped>` 并引用 `@/styles/tokens.css` 变量（不硬编码色值），图标优先复用 `@/components/ui/Icon.vue`。

## 前端渐进演进备忘（随业务碰到再顺手补，具体方案届时再细化）

- **ESLint 增量卡口**：`eslint.config.mjs` 目前仅严格检查 `src/features/**`、`src/utils/**` 与核心底座，历史页面暂在 `ignores` 中；老模块迁入 `features/` 后自动纳管。
- **Pinia 状态管理**：管理员认证已在阶段 2 使用 Pinia（Setup Store 语法），用户端登录阶段 7 迁内存 AT 时使用 Pinia，替代 `localStorage` + `window` 事件广播。
- **核心纯逻辑单测（Vitest）**：不做组件单测；待遇到 SSE 拆包、并发 401 刷新等难手工复现的纯 TS 逻辑时顺手补 Vitest。
- **后台菜单改路由 `meta` 驱动**：待新后台模块（如客服后台页）挂入 `AdminDashboard.vue` 时顺手收口，替代路径 `if` 硬编码。
- **`App.vue` 拆 `PortalLayout.vue`**：待登录阶段 7 改导航登录态或客服悬浮窗替换 `AiAssistant.vue` 时顺手拆分，让 `App.vue` 只留 `<router-view />`。
- **老页面按需还债**：老业务页不专门停工重做，改到哪个模块时顺手迁进 `src/features/<domain>/`（抽 `api.ts`、换 `@/generated/openapi`、清 `any`、换 `@/utils/date` 与 CSS 变量）。
