import type { Router } from 'vue-router'

/** 登录或恢复成功后，只允许回到实际注册的后台业务页面。 */
export function adminRedirect(router: Router, redirect: unknown): string {
  if (typeof redirect !== 'string' || !redirect.startsWith('/admin/')) {
    return '/admin/dashboard'
  }
  const target = router.resolve(redirect).matched.at(-1)
  if (target?.path.startsWith('/admin/') && target.path !== '/admin/login' && target.path !== '/admin/recover') {
    return redirect
  }
  return '/admin/dashboard'
}
