/**
 * 智能客服模块前后端共享契约类型（原型期定义，字段遵循 lowerCamelCase / ID 均为 string / 枚举大写 / ISO 8601 时间）。
 * 待业务定稿进入 OpenAPI 后，可无缝切换为 `@/generated/openapi` 生成类型。
 */

export type CsMessageRole = 'USER' | 'ASSISTANT' | 'SYSTEM'

export type CsIntent = 'RAG_QA' | 'TOOL_QUERY' | 'ESCALATE_SUGGEST' | 'GUARDRAIL_REJECT'

export type CsFeedbackRating = 'LIKE' | 'DISLIKE'

export type CsTicketStatus = 'OPEN' | 'REPLIED' | 'CLOSED'

export type CsTicketCategory = 'TICKET_PAYMENT' | 'REGISTRATION' | 'SCHEDULE' | 'OTHER'

export type CsDocumentFileType = 'PDF' | 'MARKDOWN' | 'TXT'

export type CsIndexingStatus = 'PENDING' | 'INDEXING' | 'READY' | 'FAILED'

export type CsChunkLevel = 'PARENT' | 'CHILD'

export type CsSourceType = 'PDF' | 'MARKDOWN' | 'FAQ'

export type CsActionCardType = 'ACTIVITY' | 'PAYMENT_PRODUCT' | 'ORDER'

export type CsStreamStage = 'RETRIEVING' | 'CALLING_TOOL' | 'GENERATING'

export type CsEscalationReason = 'CONSECUTIVE_REFUSAL' | 'PAYMENT_DISPUTE' | 'USER_REQUEST'

export interface CsRetrieverResource {
  chunkId: string
  docId: string
  docTitle: string
  sourceType: CsSourceType
  locator: string
  snippet: string
  score: number
  pageNum: number | null
}

export interface CsActionCard {
  type: CsActionCardType
  id: string
  title: string
  subtitle?: string
}

export interface CsTicketSuggestion {
  suggested: boolean
  reason: CsEscalationReason | null
}

export interface CsTokenUsage {
  promptTokens: number
  completionTokens: number
  latencyMs: number
}

export interface CsMessageFeedback {
  rating: CsFeedbackRating
  comment: string | null
  updatedAt: string
}

export interface CsMessage {
  id: string
  sessionId: string
  role: CsMessageRole
  content: string
  intent?: CsIntent | null
  isRefusal?: boolean
  retrieverResources?: CsRetrieverResource[]
  actionCards?: CsActionCard[]
  suggestTicket?: CsTicketSuggestion
  myFeedback?: CsMessageFeedback | null
  traceId?: string | null
  createdAt: string
}

export type CsSessionStatus = 'ACTIVE' | 'ESCALATED'

export interface CsSessionSummary {
  id: string
  title: string
  status: CsSessionStatus
  ticketId: string | null
  ticketNo: string | null
  consecutiveRefusals: number
  updatedAt: string
}

export interface CsStreamMetaEvent {
  sessionId: string
  userMessageId: string
  assistantMessageId: string
  traceId: string
}

export interface CsStreamStatusEvent {
  stage: CsStreamStage
  label: string
}

export interface CsStreamDeltaEvent {
  text: string
}

export interface CsStreamEndEvent {
  messageId: string
  intent: CsIntent
  isRefusal: boolean
  retrieverResources: CsRetrieverResource[]
  actionCards: CsActionCard[]
  suggestTicket: CsTicketSuggestion
  usage: CsTokenUsage
}

export interface CsStreamErrorEvent {
  code: string
  message: string
  traceId?: string
}

export interface CsFeedbackSubmitResponse {
  feedback: CsMessageFeedback
  suggestTicket: boolean
}

export interface CsTicketDraft {
  title: string
  category: CsTicketCategory
  aiSummary: string
}

export interface CsTicketCreateRequest {
  sessionId: string
  title: string
  category: CsTicketCategory
  aiSummary: string
  content: string
}

export interface CsTicketUnreadCountResponse {
  unreadCount: number
}

export interface CsTicketSummary {
  id: string
  ticketNo: string
  userId: string
  username: string
  sessionId: string | null
  title: string
  category: CsTicketCategory
  aiSummary: string
  status: CsTicketStatus
  userUnread: boolean
  createdAt: string
  updatedAt: string
  closedAt: string | null
}

export interface CsTicketListResponse {
  unreadCount: number
  items: CsTicketSummary[]
}

export interface CsTicketMessage {
  id: string
  ticketId: string
  senderRole: 'USER' | 'ADMIN'
  senderName: string
  content: string
  createdAt: string
}

export interface CsTicketDetail {
  ticket: CsTicketSummary
  aiMessages: CsMessage[]
  ticketMessages: CsTicketMessage[]
}

export interface CsKnowledgeDocument {
  id: string
  title: string
  fileType: CsDocumentFileType
  indexingStatus: CsIndexingStatus
  errorMessage: string | null
  chunkCount: number
  enabled: boolean
  createdAt: string
  updatedAt: string
}

export interface CsKnowledgeChunk {
  id: string
  documentId: string
  chunkLevel: CsChunkLevel
  parentId: string | null
  position: number
  content: string
  locator: string
  pageNum: number | null
  hitCount: number
}

export interface CsFaqItem {
  id: string
  question: string
  answer: string
  sourceTicketId: string | null
  sourceMessageId: string | null
  enabled: boolean
  hitCount: number
  createdAt: string
  updatedAt: string
}

export interface CsDocumentPreviewUrl {
  url: string
  expiresIn: number
}

export interface CsInsightsOverview {
  days: number
  totalSessions: number
  totalQueries: number
  estimatedFcr: number
  escalationRate: number
  refusalRate: number
  satisfactionRate: number
  avgLatencyMs: number
  intentDistribution: Record<CsIntent, number>
}

export interface CsUnsolvedItem {
  id: string
  messageId: string
  type: 'REFUSAL' | 'DISLIKE'
  question: string
  answer: string
  comment: string | null
  traceId: string | null
  createdAt: string
  distilledFaqId: string | null
}

/** 外部（如预览壳）可选注入的请求鉴权覆盖，正式环境默认走 `@/api`。 */
export interface CsRequestAuth {
  getAccessToken?: () => string | null
  extraHeaders?: Record<string, string>
}
