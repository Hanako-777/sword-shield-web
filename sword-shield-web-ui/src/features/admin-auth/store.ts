import type { AdminLoginRequest, AdminSession } from './api'
import { defineStore } from 'pinia'
import { ref } from 'vue'
import { ErrorCode } from '@/generated/openapi'
import { ApiError } from '@/http'
import { adminApi, loginAdmin, logoutAdmin, restoreAdminSession } from './api'

/** 只有明确的会话失效或账号禁用才结束后台身份。 */
export function adminSessionEnded(error: unknown): boolean {
  return error instanceof ApiError
    && (error.code === ErrorCode.ADMIN_SESSION_INVALID || error.code === ErrorCode.ACCOUNT_DISABLED)
}

/** 展示认证请求的错误；服务异常附带便于查日志的追踪号。 */
export function adminErrorMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    return error.status && error.status >= 500 && error.traceId
      ? `${error.message}（TraceId: ${error.traceId}）`
      : error.message
  }
  return fallback
}

export const useAdminAuthStore = defineStore('admin-auth', () => {
  const session = ref<AdminSession | null>(null)
  const recoveryError = ref('')

  // 1. 管理端写请求使用当前内存中的 CSRF Token。
  adminApi.interceptors.request.use((config) => {
    const method = config.method?.toLowerCase() ?? 'get'
    const csrfToken = session.value?.csrfToken
    if (csrfToken && !['get', 'head', 'options', 'trace'].includes(method) && config.url !== '/admin/auth/login') {
      config.headers.set('X-CSRF-Token', csrfToken)
    }
    return config
  })

  /** 使用账号密码登录。 */
  async function login(credentials: AdminLoginRequest) {
    session.value = await loginAdmin(credentials)
    recoveryError.value = ''
  }

  /** 恢复会话；成败交给路由决定页面去向。 */
  async function restore() {
    session.value = await restoreAdminSession()
    recoveryError.value = ''
  }

  /** Identity 确认退出后才清除内存身份。 */
  async function logout() {
    await logoutAdmin()
    clearSession()
  }

  function clearSession() {
    session.value = null
    recoveryError.value = ''
  }

  return { session, recoveryError, login, restore, logout, clearSession }
})
