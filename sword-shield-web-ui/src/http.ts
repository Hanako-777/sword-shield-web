import axios from 'axios'
import type { components } from './generated/openapi'

type Problem = components['schemas']['ProblemDetail']

/** 调用方可以按业务码处理错误。网络失败没有 HTTP 状态。 */
export class ApiError extends Error {
  constructor(
    message: string,
    readonly status?: number,
    readonly code?: Problem['code'],
    readonly traceId?: string,
    readonly errors?: Problem['errors'],
  ) {
    super(message)
  }
}

/** 两端共享 HTTP 错误解析，各自管理认证状态。 */
export function createApi() {
  const client = axios.create({ baseURL: '/api' })
  client.interceptors.response.use(undefined, (error: unknown) => {
    // 1. 取消请求仍交给调用方识别。
    if (!axios.isAxiosError<Problem>(error) || axios.isCancel(error)) throw error
    if (!error.response) {
      throw new ApiError(error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT'
        ? '请求超时，请稍后重试' : '网络连接失败，请检查网络')
    }

    // 2. 代理可能返回 HTML，只展示公开的问题详情。
    const { status, data: problem, headers } = error.response
    const detail = typeof problem?.detail === 'string' ? problem.detail : '请求失败，请稍后重试'
    throw new ApiError(detail, status, problem?.code, headers['x-trace-id'], problem?.errors)
  })
  return client
}
