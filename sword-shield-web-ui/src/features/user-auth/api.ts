import api from '@/api'

/** 请求 Identity 撤销当前刷新会话。 */
export async function logoutUser(): Promise<void> {
  await api.post('/user/auth/logout')
}
