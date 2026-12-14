import { createApi } from './http'
import { shallowRef } from 'vue'
import type { components } from './generated/openapi'

export type AdminSession = components['schemas']['AdminSessionResponse']
export const adminSession = shallowRef<AdminSession | null>(null)
const adminApi = createApi()

adminApi.interceptors.request.use((config) => {
  const method = config.method?.toLowerCase() ?? 'get'
  const csrfToken = adminSession.value?.csrfToken
  if (csrfToken && !['get', 'head', 'options', 'trace'].includes(method) && config.url !== '/admin/auth/login') {
    config.headers.set('X-CSRF-Token', csrfToken)
  }
  return config
})

export default adminApi
