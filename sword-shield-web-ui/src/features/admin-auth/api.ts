import type { components } from '@/generated/openapi'
import { createApi } from '@/http'

export type AdminSession = components['schemas']['AdminSessionResponse']
export type AdminLoginRequest = components['schemas']['LoginRequest']

export const adminApi = createApi()

/** 发送管理员凭证并取得会话摘要。 */
export async function loginAdmin(credentials: AdminLoginRequest): Promise<AdminSession> {
  const response = await adminApi.post<AdminSession>('/admin/auth/login', credentials)
  return response.data
}

/** 使用浏览器已有的 Cookie 恢复登录身份。 */
export async function restoreAdminSession(): Promise<AdminSession> {
  const response = await adminApi.get<AdminSession>('/admin/auth/me')
  return response.data
}

/** 由 Identity 销毁当前会话。 */
export async function logoutAdmin(): Promise<void> {
  await adminApi.post('/admin/auth/logout')
}
