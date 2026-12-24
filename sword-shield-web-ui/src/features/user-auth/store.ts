import type { LoginRequest, LoginResponse, RegisterRequest } from './api'
import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import { ErrorCode } from '@/generated/openapi'
import { ApiError } from '@/http'
import { loginUser, logoutUser, refreshUser, registerUser } from './api'

export const useUserAuthStore = defineStore('user-auth', () => {
  const session = ref<LoginResponse | null>(null)
  const initialized = ref(false)
  const recoveryError = ref('')
  const changingSession = ref(false)
  // 同一账号重新登录也会进入新的会话，旧请求不能跨越这条边界。
  const sessionVersion = ref(0)
  const user = computed(() => session.value?.user)
  const accessToken = computed(() => session.value?.accessToken)
  const isLoggedIn = computed(() => session.value !== null)
  let refreshPromise: Promise<void> | undefined

  function setSession(nextSession: LoginResponse | null) {
    session.value = nextSession
    initialized.value = true
    recoveryError.value = ''
  }

  /** 首屏恢复和业务请求过期，都等待同一笔刷新。 */
  function refresh(): Promise<void> {
    if (refreshPromise) return refreshPromise
    if (changingSession.value) return Promise.reject(new ApiError('登录状态正在更新，请稍后重试'))

    refreshPromise = refreshSession().finally(() => {
      refreshPromise = undefined
    })
    return refreshPromise
  }

  async function refreshSession() {
    const startedAt = performance.now()
    try {
      let refreshed
      try {
        refreshed = await refreshUser()
      } catch (error) {
        // 响应丢失时才用同一 Cookie 再试一次，留在服务端的十秒宽限期内。
        if (!(error instanceof ApiError) || error.status !== undefined
          || changingSession.value || performance.now() - startedAt >= 10000) throw error
        refreshed = await refreshUser()
      }

      // 其他标签页可能已换账号。更新身份时让原账号的请求失去重发资格。
      if (user.value?.userId !== refreshed.user.userId) sessionVersion.value++
      setSession(refreshed)
    } catch (error) {
      if (error instanceof ApiError
        && ((error.status === 401 && error.code === ErrorCode.REFRESH_TOKEN_INVALID)
          || (error.status === 403 && error.code === ErrorCode.ACCOUNT_DISABLED))) {
        sessionVersion.value++
        setSession(null)
        return
      }
      recoveryError.value = error instanceof ApiError && (error.status ?? 0) >= 500 && error.traceId
        ? `暂时无法加载，请刷新页面重试（TraceId: ${error.traceId}）`
        : '暂时无法加载，请刷新页面重试'
      throw error
    }
  }

  /** 明确操作按顺序写 Cookie，避免正在返回的刷新结果覆盖这次登录或退出。 */
  async function changeSession(operation: () => Promise<LoginResponse | null>) {
    if (changingSession.value) throw new ApiError('登录状态正在更新，请稍后重试')
    changingSession.value = true
    try {
      // 刷新失败也可以继续登录或退出，等它结束即可。
      await refreshPromise?.catch(() => {})
      const nextSession = await operation()
      sessionVersion.value++
      setSession(nextSession)
    } finally {
      changingSession.value = false
    }
  }

  function login(credentials: LoginRequest) {
    return changeSession(() => loginUser(credentials))
  }

  function register(credentials: RegisterRequest) {
    return changeSession(() => registerUser(credentials))
  }

  function logout() {
    return changeSession(async () => {
      await logoutUser()
      return null
    })
  }

  return { user, accessToken, initialized, recoveryError, changingSession, sessionVersion, isLoggedIn, refresh, login, register, logout }
})
