import { createApi } from './http'
import type { components } from './generated/openapi'

const api = createApi()

api.interceptors.request.use((config) => {
  const accessToken = localStorage.getItem('token')
  if (accessToken && !config.url?.startsWith('/user/auth/')) {
    config.headers.set('Authorization', 'Bearer ' + accessToken)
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
