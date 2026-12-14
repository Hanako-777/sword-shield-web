import { ApiError } from './http'
import { ErrorCode } from './generated/openapi'
import type { AdminSession } from './adminApi'
/**
 * 前端路由与鉴权守卫。
 *
 * - `/admin/**`：管理端路由，使用后台会话鉴权；未登录会跳转到 `/admin/login`（支持 redirect 深链）。
 * - 其它路由：用户端路由，使用 `token` 鉴权；标记为 `meta.public` 的路由允许匿名访问。
 * - 内置 JWT 过期判断：若 token 过期会清理 localStorage 并触发重新登录。
 */
import { createRouter, createWebHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import adminApi, { adminSession } from './adminApi'
import Login from './pages/Login.vue'
import Register from './pages/Register.vue'
import Home from './pages/Home.vue'
import Activities from './pages/Activities.vue'
import ActivityDetail from './pages/ActivityDetail.vue'
import ActivityLive from './pages/ActivityLive.vue'
import Articles from './pages/Articles.vue'
import ArticleDetail from './pages/ArticleDetail.vue'
import Profile from './pages/Profile.vue'
import Orders from './pages/Orders.vue'
import Points from './pages/Points.vue'
import Statistics from './pages/Statistics.vue'
import UGCSubmit from './pages/UGCSubmit.vue'
import UserSubmissions from './pages/UserSubmissions.vue'
import AdminLogin from './pages/admin/AdminLogin.vue'
import AdminDashboard from './pages/admin/AdminDashboard.vue'
import AdminHome from './pages/admin/AdminHome.vue'
import AdminActivities from './pages/admin/AdminActivities.vue'
import AdminMedia from './pages/admin/AdminMedia.vue'
import AdminMaterials from './pages/admin/AdminMaterials.vue'
import AdminArticles from './pages/admin/AdminArticles.vue'
import AdminSubmissions from './pages/admin/AdminSubmissions.vue'
import AdminLogs from './pages/admin/AdminLogs.vue'
import Exhibitors from './pages/Exhibitors.vue'
import Achievements from './pages/Achievements.vue'
import Materials from './pages/Materials.vue'
import Media from './pages/Media.vue'
import Payment from './pages/Payment.vue'

const routes = [
  { path: '/', component: Home },
  { path: '/login', component: Login, meta: { public: true } },
  { path: '/register', component: Register, meta: { public: true } },
  { path: '/activities', component: Activities },
  { path: '/activity/:id', component: ActivityDetail },
  { path: '/activity/:id/live', component: ActivityLive },
  { path: '/articles', component: Articles },
  { path: '/article/:id', component: ArticleDetail },
  { path: '/profile', component: Profile },
  { path: '/orders', component: Orders },
  { path: '/checkin', redirect: '/points' },
  { path: '/points', component: Points },
  { path: '/statistics', component: Statistics },
  { path: '/exhibitors', component: Exhibitors },
  { path: '/achievements', component: Achievements },
  { path: '/materials', component: Materials },
  { path: '/media', component: Media },
  { path: '/payment', component: Payment, meta: { public: true } },
  { path: '/submissions', component: UserSubmissions },
  { path: '/submit', component: UGCSubmit },
  { path: '/admin/login', component: AdminLogin },
  {
    path: '/admin/dashboard',
    component: AdminDashboard,
    children: [
      { path: '', component: AdminHome },
      { path: 'activities', component: AdminActivities },
      { path: 'articles', component: AdminArticles },
      { path: 'submissions', component: AdminSubmissions },
      { path: 'media', component: AdminMedia },
      { path: 'materials', component: AdminMaterials },
      { path: 'logs', component: AdminLogs }
    ]
  }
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

export default router
