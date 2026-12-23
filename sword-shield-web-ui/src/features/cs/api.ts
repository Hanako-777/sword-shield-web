import api, { getAccessToken } from '@/api'
import { adminApi } from '@/features/admin-auth/api'
import { ApiError, toApiError } from '@/http'
import type {
  CsDocumentPreviewUrl,
  CsFaqItem,
  CsFeedbackRating,
  CsFeedbackSubmitResponse,
  CsInsightsOverview,
  CsKnowledgeChunk,
  CsKnowledgeDocument,
  CsMessage,
  CsRequestAuth,
  CsSessionSummary,
  CsStreamDeltaEvent,
  CsStreamEndEvent,
  CsStreamErrorEvent,
  CsStreamMetaEvent,
  CsStreamStatusEvent,
  CsTicketCategory,
  CsTicketCreateRequest,
  CsTicketDetail,
  CsTicketDraft,
  CsTicketListResponse,
  CsTicketMessage,
  CsTicketStatus,
  CsTicketSummary,
  CsTicketUnreadCountResponse,
  CsUnsolvedItem,
} from '@/features/cs/types'

export interface StreamChatCallbacks {
  onMeta?: (event: CsStreamMetaEvent) => void
  onStatus?: (event: CsStreamStatusEvent) => void
  onDelta?: (event: CsStreamDeltaEvent) => void
  onEnd?: (event: CsStreamEndEvent) => void
  onError?: (event: CsStreamErrorEvent) => void
}

/**
 * 将异常格式化为面向用户的错误提示，5xx 异常自动附带链路追踪号。
 *
 * @param error 捕获到的未知异常
 * @param fallback 兜底提示语
 * @returns 展示给用户的文本
 */
export function formatCsError(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    if (error.status && error.status >= 500 && error.traceId) {
      return `${error.message}（追踪号：${error.traceId}）`
    }
    return error.message
  }
  if (error instanceof Error && error.message.trim()) {
    return error.message
  }
  return fallback
}

/**
 * 组装用户端请求头，优先使用外部注入凭证，否则回退到 `@/api` 的统一令牌读取器。
 *
 * @param auth 可选鉴权覆盖
 * @returns 合并后的请求头对象
 */
function buildUserHeaders(auth?: CsRequestAuth): Record<string, string> {
  const headers: Record<string, string> = { ...(auth?.extraHeaders ?? {}) }
  const token = auth?.getAccessToken ? auth.getAccessToken() : getAccessToken()
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }
  return headers
}
// 使用函数式鉴权覆盖而非直接读 localStorage，既便于预览壳切换登录态，
// 也保证未来登录阶段 7 迁移到内存令牌时无需改动本模块。

/**
 * 发起 SSE 流式客服对话请求，按事件类型实时回调并支持外部 AbortController 中断。
 *
 * @param payload 对话入参（sessionId 可为空以自动创建会话）
 * @param callbacks SSE 各事件回调
 * @param signal 用于“停止生成”的取消信号
 * @param auth 可选鉴权覆盖
 */
export async function streamCsChat(
  payload: { sessionId: string | null; message: string },
  callbacks: StreamChatCallbacks,
  signal: AbortSignal,
  auth?: CsRequestAuth,
): Promise<void> {
  // 1. 通过原生 fetch 发起 POST SSE 请求，携带登录凭证与 JSON 入参。
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: 'text/event-stream',
    ...buildUserHeaders(auth),
  }
  const response = await fetch('/api/cs/chat/stream', {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    signal,
  })

  // 2. 非 2xx 响应复用全站统一的 toApiError 归一化抛出。
  if (!response.ok) {
    let errorBody: unknown = null
    try {
      errorBody = await response.json()
    } catch {
      errorBody = null
    }
    throw toApiError(response.status, errorBody, response.headers.get('x-trace-id') ?? undefined)
  }

  // 3. 逐块读取 ReadableStream，按 SSE 空行边界解析 event 与 data。
  if (!response.body) {
    throw new ApiError('流式响应体不可用', 500)
  }
  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''

  try {
    while (true) {
      const { value, done } = await reader.read()
      if (done) break

      buffer += decoder.decode(value, { stream: true })
      const blocks = buffer.split('\n\n')
      buffer = blocks.pop() ?? ''

      for (const block of blocks) {
        dispatchSseBlock(block, callbacks)
      }
    }
    if (buffer.trim()) {
      dispatchSseBlock(buffer, callbacks)
    }
  } finally {
    reader.releaseLock()
  }
}

/**
 * 解析单段 SSE 事件块并分发到对应回调。
 *
 * @param block 单个事件文本块
 * @param callbacks 事件回调集合
 */
function dispatchSseBlock(block: string, callbacks: StreamChatCallbacks): void {
  let eventName = 'message'
  const dataLines: string[] = []

  for (const rawLine of block.split(/\r?\n/)) {
    if (rawLine.startsWith('event:')) {
      eventName = rawLine.slice(6).trim()
    } else if (rawLine.startsWith('data:')) {
      dataLines.push(rawLine.slice(5).trim())
    }
  }
  if (!dataLines.length || eventName === 'ping') return

  let parsed: unknown
  try {
    parsed = JSON.parse(dataLines.join('\n'))
  } catch {
    return
  }

  switch (eventName) {
    case 'meta':
      callbacks.onMeta?.(parsed as CsStreamMetaEvent)
      break
    case 'status':
      callbacks.onStatus?.(parsed as CsStreamStatusEvent)
      break
    case 'delta':
      callbacks.onDelta?.(parsed as CsStreamDeltaEvent)
      break
    case 'message_end':
      callbacks.onEnd?.(parsed as CsStreamEndEvent)
      break
    case 'error':
      callbacks.onError?.(parsed as CsStreamErrorEvent)
      break
  }
}

/** 获取当前用户历史会话列表。 */
export async function listCsSessions(auth?: CsRequestAuth): Promise<CsSessionSummary[]> {
  const { data } = await api.get<CsSessionSummary[]>('/cs/sessions', { headers: buildUserHeaders(auth) })
  return data
}

/** 获取指定会话的全部消息记录。 */
export async function listCsSessionMessages(sessionId: string, auth?: CsRequestAuth): Promise<CsMessage[]> {
  const { data } = await api.get<CsMessage[]>(`/cs/sessions/${encodeURIComponent(sessionId)}/messages`, {
    headers: buildUserHeaders(auth),
  })
  return data
}

/** 提交或更新消息评价（有用/没解决）。 */
export async function submitCsFeedback(
  messageId: string,
  payload: { rating: CsFeedbackRating; comment?: string },
  auth?: CsRequestAuth,
): Promise<CsFeedbackSubmitResponse> {
  const { data } = await api.put<CsFeedbackSubmitResponse>(
    `/cs/messages/${encodeURIComponent(messageId)}/feedback`,
    payload,
    { headers: buildUserHeaders(auth) },
  )
  return data
}

/** 请求 AI 根据指定会话预填转人工工单草稿。 */
export async function draftCsTicket(sessionId: string, auth?: CsRequestAuth): Promise<CsTicketDraft> {
  const { data } = await api.post<CsTicketDraft>(
    '/cs/tickets/draft',
    { sessionId },
    { headers: buildUserHeaders(auth) },
  )
  return data
}

/** C 端正式提交人工工单。 */
export async function createCsTicket(
  payload: CsTicketCreateRequest,
  auth?: CsRequestAuth,
): Promise<CsTicketSummary> {
  const { data } = await api.post<CsTicketSummary>('/cs/tickets', payload, { headers: buildUserHeaders(auth) })
  return data
}

/** C 端轻量查询本人未读工单红点数（供全站顶栏用户头像菜单调用）。 */
export async function getMyCsTicketUnreadCount(auth?: CsRequestAuth): Promise<CsTicketUnreadCountResponse> {
  const { data } = await api.get<CsTicketUnreadCountResponse>('/cs/tickets/unread-count', {
    headers: buildUserHeaders(auth),
  })
  return data
}

/** C 端获取本人「我的工单」列表及未读红点数。 */
export async function listMyCsTickets(auth?: CsRequestAuth): Promise<CsTicketListResponse> {
  const { data } = await api.get<CsTicketListResponse>('/cs/tickets', { headers: buildUserHeaders(auth) })
  return data
}

/** C 端获取本人指定工单详情（含 AI 原对话与工单留言，同时消除未读红点）。 */
export async function getMyCsTicketDetail(ticketId: string, auth?: CsRequestAuth): Promise<CsTicketDetail> {
  const { data } = await api.get<CsTicketDetail>(`/cs/tickets/${encodeURIComponent(ticketId)}`, {
    headers: buildUserHeaders(auth),
  })
  return data
}

/** C 端在未关闭工单中追加留言（状态自动切回 OPEN）。 */
export async function appendMyCsTicketMessage(
  ticketId: string,
  content: string,
  auth?: CsRequestAuth,
): Promise<CsTicketMessage> {
  const { data } = await api.post<CsTicketMessage>(
    `/cs/tickets/${encodeURIComponent(ticketId)}/messages`,
    { content },
    { headers: buildUserHeaders(auth) },
  )
  return data
}

/** C 端确认已解决并关闭工单。 */
export async function closeMyCsTicket(ticketId: string, auth?: CsRequestAuth): Promise<CsTicketSummary> {
  const { data } = await api.post<CsTicketSummary>(
    `/cs/tickets/${encodeURIComponent(ticketId)}/close`,
    undefined,
    { headers: buildUserHeaders(auth) },
  )
  return data
}

/** 动态获取 PDF 文档的临时预览链接。 */
export async function getCsDocumentPreviewUrl(docId: string, auth?: CsRequestAuth): Promise<CsDocumentPreviewUrl> {
  const { data } = await api.get<CsDocumentPreviewUrl>(`/cs/documents/${encodeURIComponent(docId)}/preview-url`, {
    headers: buildUserHeaders(auth),
  })
  return data
}

// ==================== B 端管理接口（/api/cs/admin/**） ====================

/** 管理员查询工单列表。 */
export async function listAdminCsTickets(params?: {
  status?: CsTicketStatus | ''
  category?: CsTicketCategory | ''
}): Promise<CsTicketSummary[]> {
  const { data } = await adminApi.get<CsTicketSummary[]>('/cs/admin/tickets', { params })
  return data
}

/** 管理员查询工单详情（含 AI 摘要与原对话，不清除用户未读标记）。 */
export async function getAdminCsTicketDetail(ticketId: string): Promise<CsTicketDetail> {
  const { data } = await adminApi.get<CsTicketDetail>(`/cs/admin/tickets/${encodeURIComponent(ticketId)}`)
  return data
}

/** 管理员回复工单（状态切为 REPLIED 并点亮用户红点）。 */
export async function replyAdminCsTicket(ticketId: string, content: string): Promise<CsTicketMessage> {
  const { data } = await adminApi.post<CsTicketMessage>(
    `/cs/admin/tickets/${encodeURIComponent(ticketId)}/reply`,
    { content },
  )
  return data
}

/** 管理员关闭工单。 */
export async function closeAdminCsTicket(ticketId: string): Promise<CsTicketSummary> {
  const { data } = await adminApi.post<CsTicketSummary>(`/cs/admin/tickets/${encodeURIComponent(ticketId)}/close`)
  return data
}

/** 管理员查询知识库文档列表。 */
export async function listAdminCsDocuments(): Promise<CsKnowledgeDocument[]> {
  const { data } = await adminApi.get<CsKnowledgeDocument[]>('/cs/admin/documents')
  return data
}

/** 管理员上传 PDF / Markdown / TXT 文档（返回 202 异步入库文档记录）。 */
export async function uploadAdminCsDocument(file: File, title?: string): Promise<CsKnowledgeDocument> {
  const formData = new FormData()
  formData.append('file', file)
  if (title?.trim()) {
    formData.append('title', title.trim())
  }
  const { data } = await adminApi.post<CsKnowledgeDocument>('/cs/admin/documents', formData)
  return data
}

/** 管理员查看某文档的切片列表。 */
export async function listAdminCsDocumentChunks(docId: string): Promise<CsKnowledgeChunk[]> {
  const { data } = await adminApi.get<CsKnowledgeChunk[]>(`/cs/admin/documents/${encodeURIComponent(docId)}/chunks`)
  return data
}

/** 管理员切换文档启用/下架状态。 */
export async function toggleAdminCsDocument(docId: string, enabled: boolean): Promise<CsKnowledgeDocument> {
  const { data } = await adminApi.patch<CsKnowledgeDocument>(`/cs/admin/documents/${encodeURIComponent(docId)}`, {
    enabled,
  })
  return data
}

/** 管理员删除文档及其切片。 */
export async function deleteAdminCsDocument(docId: string): Promise<void> {
  await adminApi.delete(`/cs/admin/documents/${encodeURIComponent(docId)}`)
}

/** 管理员查询 FAQ 列表。 */
export async function listAdminCsFaqs(): Promise<CsFaqItem[]> {
  const { data } = await adminApi.get<CsFaqItem[]>('/cs/admin/faqs')
  return data
}

/** 管理员新增 FAQ（支持从工单或洞察待优化清单一键沉淀）。 */
export async function createAdminCsFaq(payload: {
  question: string
  answer: string
  sourceTicketId?: string | null
  sourceMessageId?: string | null
}): Promise<CsFaqItem> {
  const { data } = await adminApi.post<CsFaqItem>('/cs/admin/faqs', payload)
  return data
}

/** 管理员修改 FAQ 内容或启用状态。 */
export async function updateAdminCsFaq(
  faqId: string,
  payload: Partial<Pick<CsFaqItem, 'question' | 'answer' | 'enabled'>>,
): Promise<CsFaqItem> {
  const { data } = await adminApi.patch<CsFaqItem>(`/cs/admin/faqs/${encodeURIComponent(faqId)}`, payload)
  return data
}

/** 管理员删除 FAQ。 */
export async function deleteAdminCsFaq(faqId: string): Promise<void> {
  await adminApi.delete(`/cs/admin/faqs/${encodeURIComponent(faqId)}`)
}

/** 管理员查询客服运营洞察概览指标。 */
export async function getAdminCsInsightsOverview(days = 7): Promise<CsInsightsOverview> {
  const { data } = await adminApi.get<CsInsightsOverview>('/cs/admin/insights/overview', { params: { days } })
  return data
}

/** 管理员查询 AI 拒答或被点踩的待优化清单。 */
export async function listAdminCsUnsolved(type?: 'REFUSAL' | 'DISLIKE'): Promise<CsUnsolvedItem[]> {
  const { data } = await adminApi.get<CsUnsolvedItem[]>('/cs/admin/insights/unsolved', {
    params: type ? { type } : undefined,
  })
  return data
}
