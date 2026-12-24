import type { InternalAxiosRequestConfig } from 'axios'
import axios from 'axios'
import { useUserAuthStore } from '@/features/user-auth/store'
import { ErrorCode } from '@/generated/openapi'
import { createApi } from './http'

type UserRequest = InternalAxiosRequestConfig & { sessionVersion?: number, retried?: boolean }

const api = createApi((client) => {
  client.interceptors.request.use((config: UserRequest) => {
    const auth = useUserAuthStore()
    if (auth.changingSession || (config.retried && config.sessionVersion !== auth.sessionVersion)) {
      throw new axios.CanceledError('登录状态已变更')
    }
    config.sessionVersion = auth.sessionVersion
    if (auth.accessToken) config.headers.set('Authorization', `Bearer ${auth.accessToken}`)
    return config
  })

  client.interceptors.response.use(undefined, async (error: unknown) => {
    if (!axios.isAxiosError<{ code?: string }>(error)
      || error.response?.status !== 401 || error.response.data?.code !== ErrorCode.ACCESS_TOKEN_INVALID) throw error

    const request: UserRequest | undefined = error.config
    if (!request || request.retried || request.signal?.aborted) throw error

    const auth = useUserAuthStore()
    if (request.sessionVersion !== auth.sessionVersion || auth.changingSession || !auth.accessToken) throw error

    // 迟到的 401 可能对应上一枚 AT。若已有新 AT，直接用它重发。
    if (request.headers.get('Authorization') === `Bearer ${auth.accessToken}`) await auth.refresh()
    if (request.sessionVersion !== auth.sessionVersion || auth.changingSession
      || !auth.accessToken || request.signal?.aborted) throw error

    // 网关在转发前拒绝了原请求，业务服务没有执行过这次操作。
    request.retried = true
    return client.request(request)
  })
})

export default api
