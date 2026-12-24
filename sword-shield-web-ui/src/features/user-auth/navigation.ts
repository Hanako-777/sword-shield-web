import type { Router } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '@/http'
import { useUserAuthStore } from './store'

export function userLoginRoute(redirect: string) {
  return { path: '/login', query: { redirect } }
}

/** 登录后只返回已注册的门户页面。 */
export function userRedirect(router: Router, raw: unknown): string {
  if (typeof raw !== 'string' || !raw.startsWith('/') || raw.startsWith('//') || raw.includes('\\')) return '/'
  const target = router.resolve(raw)
  return target.meta.portal && !target.meta.authEntry && target.name !== 'NotFound' ? target.fullPath : '/'
}

/** 公开页上的个人操作等待身份确定，再决定继续、去登录或提示失败。 */
export function useRequireUser() {
  const auth = useUserAuthStore()
  const router = useRouter()
  const route = useRoute()

  return async function requireUser(): Promise<boolean> {
    if (auth.changingSession) return false
    if (!auth.initialized) {
      try {
        await auth.refresh()
      } catch (error) {
        ElMessage.error(userAuthErrorMessage(error, '暂时无法确认登录状态，请重试'))
        return false
      }
    }
    if (auth.isLoggedIn) return !auth.changingSession
    void router.push(userLoginRoute(route.fullPath))
    return false
  }
}

export function userAuthErrorMessage(error: unknown, fallback: string): string {
  if (!(error instanceof ApiError)) return fallback
  return (error.status ?? 0) >= 500 && error.traceId
    ? `${error.message}（TraceId: ${error.traceId}）`
    : error.message
}
