import { ElMessage } from 'element-plus'
import type { RouteRecordRaw } from 'vue-router'
import { createRouter, createWebHistory } from 'vue-router'
import { adminApi } from '@/features/admin-auth/api'
import { adminErrorMessage, adminSessionEnded, useAdminAuthStore } from '@/features/admin-auth/store'
import { userLoginRoute } from '@/features/user-auth/navigation'
import { useUserAuthStore } from '@/features/user-auth/store'

/** 门户公开页直接渲染，只有依赖个人身份的页面需要先确认会话。 */
const routes: RouteRecordRaw[] = [
  {
    path: '/',
    component: () => import('@/layouts/PortalLayout.vue'),
    meta: { portal: true },
    children: [
      { path: '/', component: () => import('./pages/Home.vue') },
      { path: '/login', component: () => import('@/features/user-auth/UserLogin.vue'), meta: { authEntry: true } },
      { path: '/register', component: () => import('@/features/user-auth/UserRegister.vue'), meta: { authEntry: true } },
      { path: '/activities', component: () => import('./pages/Activities.vue') },
      { path: '/activity/:id', component: () => import('./pages/ActivityDetail.vue') },
      { path: '/activity/:id/live', component: () => import('./pages/ActivityLive.vue') },
      { path: '/articles', component: () => import('./pages/Articles.vue') },
      { path: '/article/:id', component: () => import('./pages/ArticleDetail.vue') },
      { path: '/profile', component: () => import('./pages/Profile.vue'), meta: { requiresAuth: true } },
      { path: '/orders', component: () => import('./pages/Orders.vue'), meta: { requiresAuth: true } },
      { path: '/checkin', redirect: '/points' },
      { path: '/points', component: () => import('./pages/Points.vue'), meta: { requiresAuth: true } },
      { path: '/statistics', component: () => import('./pages/Statistics.vue') },
      { path: '/exhibitors', component: () => import('./pages/Exhibitors.vue') },
      { path: '/achievements', component: () => import('./pages/Achievements.vue') },
      { path: '/materials', component: () => import('./pages/Materials.vue') },
      { path: '/media', component: () => import('./pages/Media.vue') },
      { path: '/payment', component: () => import('./pages/Payment.vue') },
      { path: '/submissions', component: () => import('./pages/UserSubmissions.vue'), meta: { requiresAuth: true } },
      { path: '/submit', component: () => import('./pages/UGCSubmit.vue'), meta: { requiresAuth: true } },
      { path: '/:pathMatch(.*)*', name: 'NotFound', component: () => import('./pages/NotFound.vue') },
    ],
  },
  { path: '/admin/login', component: () => import('@/features/admin-auth/AdminLogin.vue') },
  { path: '/admin/recover', component: () => import('@/features/admin-auth/AdminRecovery.vue') },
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

/** 保留后台深链接，供登录成功后返回。 */
function adminLoginRoute(redirect: string) {
  return { path: '/admin/login', query: { redirect } }
}

adminApi.interceptors.response.use(undefined, (error: unknown) => {
  const auth = useAdminAuthStore()
  const current = router.currentRoute.value
  if (adminSessionEnded(error) && auth.session && current.path.startsWith('/admin/')
      && current.path !== '/admin/login' && current.path !== '/admin/recover') {
    auth.clearSession()
    void router.replace(adminLoginRoute(current.fullPath))
  }
  throw error
})

router.beforeEach(async (to) => {
  if (to.path === '/admin' || to.path.startsWith('/admin/')) {
    const auth = useAdminAuthStore()
    if (to.path === '/admin/login' || to.path === '/admin/recover' || auth.session) return

    // 刷新或打开后台深链接时，使用浏览器已有的 Cookie 恢复身份。
    try {
      await auth.restore()
      return
    } catch (error) {
      if (adminSessionEnded(error)) return adminLoginRoute(to.fullPath)
      // 服务器故障时给用户保留重试入口，而不是取消首屏导航。
      auth.recoveryError = adminErrorMessage(error, '无法恢复后台登录，请稍后重试')
      return { path: '/admin/recover', query: { redirect: to.fullPath } }
    }
  }

  if (to.meta.authEntry) return
  const auth = useUserAuthStore()
  if (!to.meta.requiresAuth) {
    if (!auth.initialized && !auth.changingSession) void auth.refresh().catch(() => {})
    return
  }

  if (!auth.initialized) {
    try {
      await auth.refresh()
    } catch {
      // 保留首屏地址，由门户布局显示错误，个人页面先不挂载。
      return
    }
  }
  if (!auth.isLoggedIn) return userLoginRoute(to.fullPath)

})

router.onError((error) => {
  console.error('[Router Error]', error)
  ElMessage.error('页面资源加载失败，请刷新页面后重试')
})
// 懒加载分包在版本更新后可能短暂 404，兜底提示用户刷新而不是点击无反应。

export default router
