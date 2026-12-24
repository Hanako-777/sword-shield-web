import type { AxiosInstance } from 'axios'
import axios from 'axios'
import type { components } from './generated/openapi'

type ApiErrorBody = components['schemas']['ApiErrorResponse']

/** 统一的前端 API 错误对象，调用方可按 code 分支、按 errors 标红表单。网络失败无 HTTP 状态。 */
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status?: number,
    readonly code?: ApiErrorBody['code'],
    readonly traceId?: string,
    readonly errors?: ApiErrorBody['errors'],
  ) {
    super(message)
  }
}

/**
 * 将后端或代理返回的非 2xx 响应归一化为 ApiError。
 *
 * @param status HTTP 状态码
 * @param data 解析后的响应体（可能是 ApiErrorResponse、其他对象或中间代理返回的非 JSON 内容）
 * @param headerTraceId 响应头 X-Trace-Id，用于正文缺少 traceId 时兜底
 * @returns 统一的 ApiError 实例
 */
export function toApiError(status: number, data: unknown, headerTraceId?: string): ApiError {
  // 1. 校验响应体结构，兼容中间代理返回 HTML 或非 JSON 正文的场景。
  const body = data && typeof data === 'object' ? (data as Partial<ApiErrorBody>) : undefined

  // 2. 提取面向用户的错误提示和链路追踪号，正文缺失时使用安全兜底值。
  const message = typeof body?.message === 'string' && body.message.trim()
    ? body.message : '请求失败，请稍后重试'
  const traceId = typeof body?.traceId === 'string' && body.traceId
    ? body.traceId : headerTraceId

  return new ApiError(message, status, body?.code, traceId, body?.errors)
}
// 同时服务于 Axios 拦截器和原生 fetch（如 SSE 流式接口），保证全站错误模型一致。

/** 两端共享 HTTP 客户端与错误解析，各自管理认证状态。 */
export function createApi(configure?: (client: AxiosInstance) => void) {
  const client = axios.create({ baseURL: '/api' })
  // 用户端先处理原始 401，再将最终失败统一转换成 ApiError。
  configure?.(client)
  client.interceptors.response.use(undefined, (error: unknown) => {
    // 1. 主动取消请求保持 Axios 原始异常，交给调用方自行识别。
    if (!axios.isAxiosError<ApiErrorBody>(error) || axios.isCancel(error)) throw error

    // 2. 断网或超时没有 HTTP 响应，不附带 status，避免误清登录态。
    if (!error.response) {
      throw new ApiError(error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT'
        ? '请求超时，请稍后重试' : '网络连接失败，请检查网络')
    }

    // 3. 复用统一错误归一化函数，构造与 fetch 一致的 ApiError。
    const { status, data, headers } = error.response
    const headerTraceId = typeof headers['x-trace-id'] === 'string' ? headers['x-trace-id'] : undefined
    throw toApiError(status, data, headerTraceId)
  })
  return client
}

/** 公开读取与用户认证接口不附加 Bearer。 */
export const publicApi = createApi()
