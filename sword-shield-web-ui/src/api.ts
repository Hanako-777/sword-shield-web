import { createApi } from './http'
import type { components } from './generated/openapi'

const api = createApi()

/**
 * 读取当前用户端的访问令牌。
 *
 * @returns 已登录返回 Access Token 字符串，未登录返回 null
 */
export function getAccessToken(): string | null {
  return localStorage.getItem('token')
}
// 统一收口用户凭证读取，避免业务模块散落直读 localStorage，
// 便于登录阶段 7 平滑迁移到内存存储或 Pinia。

/**
 * 判断当前用户端是否处于已登录状态。
 *
 * @returns 存在访问令牌返回 true，否则返回 false
 */
export function isUserLoggedIn(): boolean {
  return Boolean(getAccessToken())
}

api.interceptors.request.use((config) => {
  const accessToken = getAccessToken()
  if (accessToken && !config.url?.startsWith('/user/auth/')) {
    config.headers.set('Authorization', `Bearer ${accessToken}`)
  }
  return config
})

/** 用登录或注册响应更新导航栏。凭证存储在阶段 7 迁移。 */
export function saveLogin({ accessToken, user }: components['schemas']['LoginResponse']) {
  localStorage.setItem('token', accessToken)
  localStorage.setItem('userId', user.userId)
  localStorage.setItem('username', user.nickname || user.username)
  localStorage.setItem('userAvatar', user.avatarUrl || '')
  window.dispatchEvent(new Event('user-login'))
}

export default api
