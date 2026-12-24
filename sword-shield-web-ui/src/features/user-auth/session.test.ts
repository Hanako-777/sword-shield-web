import type { IncomingMessage, ServerResponse } from 'node:http'
import { createServer } from 'node:http'
import { createPinia, setActivePinia } from 'pinia'
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import api from '@/api'
import { useUserAuthStore } from '@/features/user-auth/store'
import { ErrorCode } from '@/generated/openapi'
import { publicApi } from '@/http'

type Handler = (request: IncomingMessage, response: ServerResponse) => void | Promise<void>
let handle: Handler
const server = createServer((request, response) => { void handle(request, response) })
const login = { username: 'portal-user', password: 'test-only' }
const userSession = (accessToken: string, userId = '1') => ({
  accessToken,
  user: { userId, username: 'portal-user', nickname: null, avatarUrl: null },
})

function respond(response: ServerResponse, status: number, body?: object) {
  response.writeHead(status, { 'Content-Type': 'application/json', 'X-Trace-Id': 'test-trace' })
  response.end(JSON.stringify(body))
}

function rejectToken(response: ServerResponse) {
  respond(response, 401, { code: ErrorCode.ACCESS_TOKEN_INVALID, message: '访问令牌无效' })
}

beforeAll(async () => {
  const listening = Promise.withResolvers<void>()
  server.listen(0, '127.0.0.1', listening.resolve)
  await listening.promise
  const address = server.address()
  if (!address || typeof address === 'string') throw new Error('本地 HTTP 测试服务未启动')
  api.defaults.baseURL = publicApi.defaults.baseURL = `http://127.0.0.1:${address.port}/api`
})

beforeEach(() => setActivePinia(createPinia()))

afterAll(async () => {
  server.closeAllConnections()
  await new Promise<void>((resolve, reject) => server.close(error => error ? reject(error) : resolve()))
})

describe('用户端请求与会话', () => {
  it('并发的旧 AT 只刷新一次，迟到的 401 直接复用新的 AT', async () => {
    const threeOldRequests = Promise.withResolvers<void>()
    const fourthResponse = Promise.withResolvers<void>()
    const oldHeaders: string[] = []
    let refreshes = 0
    let resends = 0
    handle = async (request, response) => {
      if (request.url === '/api/user/auth/login') return respond(response, 200, userSession('old'))
      if (request.url === '/api/user/auth/refresh') {
        refreshes++
        await threeOldRequests.promise
        return respond(response, 200, userSession('new'))
      }
      if (request.headers.authorization === 'Bearer old') {
        if (request.url?.endsWith('attempt=4')) {
          await fourthResponse.promise
        } else {
          oldHeaders.push(request.headers.authorization)
          if (oldHeaders.length === 3) threeOldRequests.resolve()
        }
        return rejectToken(response)
      }
      if (request.headers.authorization === 'Bearer new') resends++
      respond(response, 200)
    }
    await useUserAuthStore().login(login)
    const requests = [1, 2, 3, 4].map(attempt => api.post('/activity/register', { activityId: 12 }, { params: { attempt } }))
    try {
      await Promise.all(requests.slice(0, 3))
    } finally {
      fourthResponse.resolve()
    }
    await requests[3]
    expect(refreshes).toBe(1)
    expect(oldHeaders).toHaveLength(3)
    expect(resends).toBe(4)
  })

  it('同一次刷新最多重试一次没有 HTTP 响应的请求，再重发业务请求一次', async () => {
    let refreshes = 0
    let writes = 0
    handle = (request, response) => {
      if (request.url === '/api/user/auth/login') return respond(response, 200, userSession('old'))
      if (request.url === '/api/user/auth/refresh') {
        if (++refreshes === 1) return void request.socket.destroy()
        return respond(response, 200, userSession('new'))
      }
      writes++
      rejectToken(response)
    }

    const auth = useUserAuthStore()
    await auth.login(login)
    await expect(api.post('/activity/register')).rejects.toMatchObject({ code: ErrorCode.ACCESS_TOKEN_INVALID })
    expect(refreshes).toBe(2)
    expect(writes).toBe(2)
    expect(auth.accessToken).toBe('new')
  })

  it('没有网络响应且第二次仍失败时停止重试，服务错误也不会退出', async () => {
    let refreshes = 0
    let serverError = false
    handle = (request, response) => {
      if (request.url === '/api/user/auth/login') return respond(response, 200, userSession('old'))
      refreshes++
      if (serverError) return respond(response, 500, { code: ErrorCode.INTERNAL_ERROR })
      request.socket.destroy()
    }
    const auth = useUserAuthStore()
    await auth.login(login)
    await expect(auth.refresh()).rejects.toMatchObject({ message: '网络连接失败，请检查网络' })
    expect(refreshes).toBe(2)
    serverError = true
    await expect(auth.refresh()).rejects.toMatchObject({ status: 500, traceId: 'test-trace' })
    expect(refreshes).toBe(3)
    expect(auth.accessToken).toBe('old')
  })

  it('明确确认会话失效后清除登录状态', async () => {
    handle = (request, response) => {
      if (request.url === '/api/user/auth/login') return respond(response, 200, userSession('old'))
      respond(response, 401, { code: ErrorCode.REFRESH_TOKEN_INVALID })
    }
    const auth = useUserAuthStore()
    await auth.login(login)
    await auth.refresh()
    expect(auth.initialized).toBe(true)
    expect(auth.isLoggedIn).toBe(false)
    expect(auth.recoveryError).toBe('')
  })

  it('刷新 Cookie 换成了另一个账号时，旧请求不能用新身份重发', async () => {
    let writes = 0
    handle = (request, response) => {
      if (request.url === '/api/user/auth/login') return respond(response, 200, userSession('old'))
      if (request.url === '/api/user/auth/refresh') return respond(response, 200, userSession('other', '2'))
      writes++
      rejectToken(response)
    }
    const auth = useUserAuthStore()
    await auth.login(login)
    await expect(api.post('/activity/register')).rejects.toMatchObject({ code: ErrorCode.ACCESS_TOKEN_INVALID })
    expect(auth.user?.userId).toBe('2')
    expect(writes).toBe(1)
  })

  it('退出等待正在进行的刷新，期间旧写请求不会重发', async () => {
    const refreshArrived = Promise.withResolvers<void>()
    const finishRefresh = Promise.withResolvers<void>()
    const order: string[] = []
    handle = async (request, response) => {
      if (request.url === '/api/user/auth/login') return respond(response, 200, userSession('old'))
      if (request.url === '/api/user/auth/refresh') {
        refreshArrived.resolve()
        await finishRefresh.promise
        order.push('refresh')
        return respond(response, 200, userSession('new'))
      }
      if (request.url === '/api/user/auth/logout') {
        order.push('logout')
        return respond(response, 204)
      }
      order.push('business')
      rejectToken(response)
    }

    const auth = useUserAuthStore()
    await auth.login(login)
    const rejected = expect(api.post('/activity/register')).rejects.toMatchObject({ code: ErrorCode.ACCESS_TOKEN_INVALID })
    await refreshArrived.promise
    const signedOut = auth.logout()
    finishRefresh.resolve()
    await Promise.all([rejected, signedOut])
    expect(order).toEqual(['business', 'refresh', 'logout'])
    expect(auth.isLoggedIn).toBe(false)
  })

  it('公开读取和用户认证请求都不附加当前 AT', async () => {
    const received: Array<string | undefined> = []
    handle = (request, response) => {
      received.push(request.headers.authorization)
      if (request.url === '/api/user/auth/login') return respond(response, 200, userSession('old'))
      respond(response, 200)
    }
    await useUserAuthStore().login(login)
    await publicApi.get('/activity/detail', { params: { id: 12 } })
    await useUserAuthStore().logout()
    expect(received).toEqual([undefined, undefined, undefined])
  })
})
