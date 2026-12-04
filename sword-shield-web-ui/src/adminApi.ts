import axios from 'axios'
import { shallowRef } from 'vue'

type AdminSession = {
  username: string
  nickname?: string
  csrfToken: string
}

// 管理员信息和 CSRF token 仅保存在当前页面。刷新后用 HttpOnly Cookie 向 Identity 恢复。
export const adminSession = shallowRef<AdminSession | null>(null)

const adminApi = axios.create({
  baseURL: '/api',
  validateStatus: () => true,
})

// 旧版把后台 Bearer 存在浏览器里，升级后清理该凭证。
localStorage.removeItem('adminToken')

adminApi.interceptors.request.use((config) => {
  const method = config.method?.toLowerCase() ?? 'get'
  const csrfToken = adminSession.value?.csrfToken
  if (csrfToken && !['get', 'head', 'options', 'trace'].includes(method) && config.url !== '/admin/auth/login') {
    config.headers.set('X-CSRF-Token', csrfToken)
  }
  return config
})

adminApi.interceptors.response.use((response) => {
  const data = response.data as any
  if (data && typeof data.code === 'number') {
    return response
  }
  response.data = { code: response.status || 500, message: '请求失败', data: null }
  return response
})

export default adminApi
