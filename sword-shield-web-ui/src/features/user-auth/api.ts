import type { components } from '@/generated/openapi'
import { publicApi } from '@/http'

export type LoginResponse = components['schemas']['LoginResponse']
export type LoginRequest = components['schemas']['LoginRequest']
export type RegisterRequest = components['schemas']['RegisterRequest']

export async function loginUser(credentials: LoginRequest): Promise<LoginResponse> {
  return (await publicApi.post<LoginResponse>('/user/auth/login', credentials)).data
}

export async function registerUser(credentials: RegisterRequest): Promise<LoginResponse> {
  return (await publicApi.post<LoginResponse>('/user/auth/register', credentials)).data
}

/** 浏览器自动携带刷新 Cookie；每次尝试最多等四秒。 */
export async function refreshUser(): Promise<LoginResponse> {
  return (await publicApi.post<LoginResponse>('/user/auth/refresh', undefined, { timeout: 4000 })).data
}

export async function logoutUser(): Promise<void> {
  await publicApi.post('/user/auth/logout')
}
