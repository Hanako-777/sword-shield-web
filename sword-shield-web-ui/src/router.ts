import { ElMessage } from 'element-plus'
import { createRouter, createWebHistory } from 'vue-router'
import adminApi, { adminSession } from './adminApi'
import { ErrorCode } from './generated/openapi'
import { ApiError } from './http'
import type { AdminSession } from './adminApi'

/**
 * 前端路由与鉴权守卫。
 *
 * - 全站页面采用动态懒加载，避免首屏打包后台或冷门页面代码。
 * - `/admin/**`：管理端路由，使用后台会话鉴权；未登录会跳转到 `/admin/login`（支持 redirect 深链）。
 * - 其它路由：用户端路由，使用 `token` 鉴权；标记为 `meta.public` 的路由允许匿名访问。
 * - 内置 JWT 过期判断：若 token 过期会清理 localStorage 并触发重新登录。
 */
const routes = [
  { path: '/', component: () => import('./pages/Home.vue') },
  { path: '/login', component: () => import('./pages/Login.vue'), meta: { public: true } },
  { path: '/register', component: () => import('./pages/Register.vue'), meta: { public: true } },
  { path: '/activities', component: () => import('./pages/Activities.vue') },
  { path: '/activity/:id', component: () => import('./pages/ActivityDetail.vue') },
  { path: '/activity/:id/live', component: () => import('./pages/ActivityLive.vue') },
  { path: '/articles', component: () => import('./pages/Articles.vue') },
  { path: '/article/:id', component: () => import('./pages/ArticleDetail.vue') },
  { path: '/profile', component: () => import('./pages/Profile.vue') },
  { path: '/orders', component: () => import('./pages/Orders.vue') },
  { path: '/checkin', redirect: '/points' },
  { path: '/points', component: () => import('./pages/Points.vue') },
  { path: '/statistics', component: () => import('./pages/Statistics.vue') },
  { path: '/exhibitors', component: () => import('./pages/Exhibitors.vue') },
  { path: '/achievements', component: () => import('./pages/Achievements.vue') },
  { path: '/materials', component: () => import('./pages/Materials.vue') },
  { path: '/media', component: () => import('./pages/Media.vue') },
  { path: '/payment', component: () => import('./pages/Payment.vue'), meta: { public: true } },
  { path: '/submissions', component: () => import('./pages/UserSubmissions.vue') },
  { path: '/submit', component: () => import('./pages/UGCSubmit.vue') },
  { path: '/admin/login', component: () => import('./pages/admin/AdminLogin.vue') },
  {
    path: '/admin/dashboard',
    component: () => import('./pages/admin/AdminDashboard.vue'),
    children: [
      { path: '', component: () => import('./pages/admin/AdminHome.vue') },
      { path: 'activities', component: () => import('./pages/admin/AdminActivities.vue') },
      { path: 'articles', component: () => import('./pages/admin/AdminArticles.vue') },
      { path: 'submissions', component: () => import('./pages/admin/AdminSubmissions.vue') },
      { path: 'media', component: () => import('./pages/admin/AdminMedia.vue') },
      { path: 'materials', component: () => import('./pages/admin/AdminMaterials.vue') },
      { path: 'logs', component: () => import('./pages/admin/AdminLogs.vue') },
    ],
  },
  { path: '/:pathMatch(.*)*', name: 'NotFound', component: () => import('./pages/NotFound.vue'), meta: { public: true } },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior(to, _from, savedPosition) {
    if (to.hash) {
      return { el: to.hash, behavior: 'smooth' }
    }
    if (savedPosition) {
      return savedPosition
    }
    return { top: 0, left: 0 }
  }
})

type JwtPayload = {
  /** JWT 过期时间（秒级时间戳）。 */
  exp?: number
}

function getJwtExpiryMs(token: string): number | null {
  try {
    const payloadPart = token.split('.')[1]
    if (!payloadPart) return null
    const base64 = payloadPart.replace(/-/g, '+').replace(/_/g, '/')
    const padded = base64.padEnd(base64.length + ((4 - (base64.length % 4)) % 4), '=')
    const payload = JSON.parse(atob(padded)) as JwtPayload
    if (typeof payload.exp !== 'number') return null
    return payload.exp * 1000
  } catch {
    return null
  }
}

function isJwtExpired(token: string): boolean {
  const expMs = getJwtExpiryMs(token)
  if (!expMs) return true
  return Date.now() >= expMs
}

function clearUserAuth() {
  localStorage.removeItem('token')
  localStorage.removeItem('userId')
  localStorage.removeItem('username')
  localStorage.removeItem('userAvatar')
}

/** 保留后台深链接，供登录成功后返回。 */
function adminLoginRoute(redirect: string) {
  return { path: '/admin/login', query: { redirect } }
}

/** 普通 403 和网络异常都不应清除后台身份。 */
function adminSessionEnded(error: unknown) {
  return error instanceof ApiError && (error.code === ErrorCode.ADMIN_SESSION_INVALID
    || error.code === ErrorCode.ACCOUNT_DISABLED)
}

adminApi.interceptors.response.use(undefined, (error: unknown) => {
  if (adminSessionEnded(error) && adminSession.value) {
    adminSession.value = null
    const current = router.currentRoute.value
    if (current.path.startsWith('/admin/') && current.path !== '/admin/login') {
      void router.replace(adminLoginRoute(current.fullPath))
    }
  }
  throw error
})

router.beforeEach(async (to) => {
  if (to.path === '/admin' || to.path.startsWith('/admin/')) {
    if (to.path === '/admin/login' || adminSession.value) return

    // 刷新或打开后台深链接时，使用浏览器携带的会话 Cookie 恢复身份。
    try {
      const { data } = await adminApi.get<AdminSession>('/admin/auth/me')
      adminSession.value = data
      return
    } catch (error) {
      if (adminSessionEnded(error)) return adminLoginRoute(to.fullPath)
      ElMessage.error(error instanceof ApiError ? error.message : '无法恢复后台登录，请稍后重试')
      return false
    }
  }

  const isPublic = to.matched.some((record) => record.meta.public)
  const token = localStorage.getItem('token')
  const tokenExpired = token ? isJwtExpired(token) : false
  if (token && tokenExpired) {
    clearUserAuth()
  }
  const action = Array.isArray(to.query.action) ? to.query.action[0] : (to.query.action as string | undefined)
  const requiresActionAuth = to.path.startsWith('/activity') && action === 'register'
  if ((!isPublic || requiresActionAuth) && (!token || tokenExpired)) {
    return {
      path: '/login',
      query: { redirect: to.fullPath }
    }
  }
})

router.onError((error) => {
  console.error('[Router Error]', error)
  ElMessage.error('页面资源加载失败，请刷新页面后重试')
})
// 懒加载分包在版本更新后可能短暂 404，兜底提示用户刷新而不是点击无反应。

export default router
