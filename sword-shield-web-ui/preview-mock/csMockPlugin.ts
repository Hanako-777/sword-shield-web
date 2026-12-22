import type { Connect, Plugin } from 'vite'
import type {
  CsActionCard,
  CsFeedbackRating,
  CsIntent,
  CsKnowledgeDocument,
  CsMessage,
  CsRetrieverResource,
  CsStreamStage,
  CsTicketCategory,
  CsTicketCreateRequest,
  CsTicketSummary,
} from '../src/features/cs/types'
import { createInitialCsStore, SAMPLE_RESOURCES, type CsMockStore } from './csFixtures'

type Req = Connect.IncomingMessage
type Res = Parameters<Connect.NextHandleFunction>[1]

interface MockScenario {
  stage: CsStreamStage
  stageLabel: string
  intent: CsIntent
  isRefusal: boolean
  answer: string
  resources: CsRetrieverResource[]
  actionCards: CsActionCard[]
  suggestReason: 'CONSECUTIVE_REFUSAL' | 'PAYMENT_DISPUTE' | 'USER_REQUEST' | null
}

function nowIso(): string {
  return new Date().toISOString()
}

function traceId(): string {
  return `tr-${crypto.randomUUID().slice(0, 8)}`
}

function sendJson(res: Res, status: number, body: unknown, tid = traceId()): void {
  res.statusCode = status
  res.setHeader('Content-Type', 'application/json; charset=utf-8')
  res.setHeader('Cache-Control', 'no-store')
  res.setHeader('X-Trace-Id', tid)
  res.end(JSON.stringify(body))
}

function sendError(res: Res, status: number, code: string, message: string, errors?: Record<string, string>): void {
  const tid = traceId()
  sendJson(res, status, { code, message, traceId: tid, ...(errors ? { errors } : {}) }, tid)
}

function sendNoContent(res: Res): void {
  res.statusCode = 204
  res.setHeader('X-Trace-Id', traceId())
  res.end()
}

async function readJsonBody(req: Req): Promise<Record<string, unknown>> {
  const chunks: Buffer[] = []
  for await (const chunk of req) {
    chunks.push(typeof chunk === 'string' ? Buffer.from(chunk) : chunk)
  }
  const raw = Buffer.concat(chunks).toString('utf-8').trim()
  if (!raw) return {}
  const parsed: unknown = JSON.parse(raw)
  if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
    throw new TypeError('INVALID_JSON_OBJECT')
  }
  return parsed as Record<string, unknown>
}

async function readRawBody(req: Req): Promise<string> {
  const chunks: Buffer[] = []
  for await (const chunk of req) {
    chunks.push(typeof chunk === 'string' ? Buffer.from(chunk) : chunk)
  }
  return Buffer.concat(chunks).toString('utf-8')
}

function isUserAuthorized(req: Req): boolean {
  const auth = req.headers.authorization
  return typeof auth === 'string' && auth.startsWith('Bearer ') && auth.length > 7
}

function pickScenario(question: string, store: CsMockStore): MockScenario {
  const q = question.toLowerCase()

  if (q.includes('扣款') || q.includes('支付异常') || q.includes('没更新')) {
    return {
      stage: 'CALLING_TOOL',
      stageLabel: '正在核对您的实时订单与支付状态...',
      intent: 'ESCALATE_SUGGEST',
      isRefusal: false,
      answer:
        '已查询您的订单 **ORD202612220088**，当前仍显示 **待支付**。\n- 涉及已扣款但状态未同步属于支付异常，AI 无权修改交易状态\n- 建议您立即点击下方按钮提交人工工单，附带本次对话由专员核查回调流水',
      resources: [],
      actionCards: [{ type: 'ORDER', id: 'ORD202612220088', title: '订单 ORD202612220088', subtitle: 'VIP 通票 · 待支付' }],
      suggestReason: 'PAYMENT_DISPUTE',
    }
  }

  if (q.includes('转人工') || q.includes('人工客服') || q.includes('找客服')) {
    return {
      stage: 'GENERATING',
      stageLabel: '正在为您准备人工工单入口...',
      intent: 'ESCALATE_SUGGEST',
      isRefusal: false,
      answer: '好的，已为您准备好人工工单提交入口。点击下方卡片后，系统会自动总结刚才的对话供您核对，无需重复描述。',
      resources: [],
      actionCards: [],
      suggestReason: 'USER_REQUEST',
    }
  }

  if (q.includes('退票') || q.includes('退改') || q.includes('发票') || q.includes('vip')) {
    const docEnabled = store.documents.find((d) => d.id === 'doc-md-ticket')?.enabled ?? true
    if (!docEnabled) {
      return {
        stage: 'RETRIEVING',
        stageLabel: '正在检索大会票务规则文档...',
        intent: 'RAG_QA',
        isRefusal: true,
        answer: '抱歉，票务退改规则文档当前已下架，暂无法检索到有效条款。您可以稍后再试或提交人工工单确认。',
        resources: [],
        actionCards: [],
        suggestReason: null,
      }
    }
    return {
      stage: 'RETRIEVING',
      stageLabel: '正在检索大会票务规则文档...',
      intent: 'RAG_QA',
      isRefusal: false,
      answer:
        '根据大会最新票务规则，**VIP 通票（¥1280）**退改与发票说明如下：\n- **开会前 48 小时以上**：可在“我的订单”页面自助申请全额退款\n- **开会前 48 小时内**：不支持线上直接退票，如有特殊情况需提交人工工单审核\n- **电子发票**：支付成功后 7 个工作日内可在订单页申请开具',
      resources: [SAMPLE_RESOURCES.refundRule],
      actionCards: [{ type: 'PAYMENT_PRODUCT', id: '1', title: '西湖论剑大会 · VIP 通票', subtitle: '¥1280 · 含主论坛、分论坛及资料包' }],
      suggestReason: null,
    }
  }

  if (q.includes('白皮书') || q.includes('数据入表') || q.includes('数据资源')) {
    return {
      stage: 'RETRIEVING',
      stageLabel: '正在检索大会公开白皮书 PDF...',
      intent: 'RAG_QA',
      isRefusal: false,
      answer:
        '《2025 企业数据资源入表实践白皮书》建议企业按 **五步法** 推进数据资产入表：\n- 第一步：全量数据盘点与分类分级\n- 第二步：合规确权与隐私脱敏审计（避免未经授权的个人信息资产错误入表）\n- 第三步：研发与治理成本归集\n- 第四步：全生命周期安全防护\n- 第五步：符合会计准则的财务入表披露',
      resources: [SAMPLE_RESOURCES.whitepaperData],
      actionCards: [],
      suggestReason: null,
    }
  }

  if (q.includes('活动') || q.includes('议程') || q.includes('日程') || q.includes('余票') || q.includes('明天')) {
    return {
      stage: 'CALLING_TOOL',
      stageLabel: '正在查询实时活动列表与余票...',
      intent: 'TOOL_QUERY',
      isRefusal: false,
      answer:
        '为您查到近期热门可报名场次（实时余票）：\n- **AI 与网络安全融合创新论坛**：C 厅 · 刘智能/赵创新 · 剩余 **13 席**\n- **网络安全攻防演练分论坛**：A 厅 · 陈安全/李防护 · 剩余 **68 席**\n- **云安全与零信任架构实践**：D 厅 · 周云计算/吴零信任 · 剩余 **44 席**',
      resources: [],
      actionCards: [
        { type: 'ACTIVITY', id: '4', title: 'AI 与网络安全融合创新论坛', subtitle: 'C 厅 · 剩余 13 席' },
        { type: 'ACTIVITY', id: '2', title: '网络安全攻防演练分论坛', subtitle: 'A 厅 · 剩余 68 席' },
      ],
      suggestReason: null,
    }
  }

  if (q.includes('订单') || q.includes('我的票') || q.includes('买了')) {
    return {
      stage: 'CALLING_TOOL',
      stageLabel: '正在查询您的个人订单记录...',
      intent: 'TOOL_QUERY',
      isRefusal: false,
      answer:
        '为您查到当前账号下的 2 笔近期订单：\n- **ORD202612220088**：VIP 通票（¥1280）· 状态 **待支付**\n- **ORD202612200012**：大会嘉宾 PPT 资料包（¥99）· 状态 **已支付**',
      resources: [],
      actionCards: [{ type: 'ORDER', id: 'ORD202612220088', title: '我的购票订单', subtitle: '共 2 笔 · 1 笔待支付' }],
      suggestReason: null,
    }
  }

  if (q.includes('签到') || q.includes('证件') || q.includes('入场')) {
    return {
      stage: 'RETRIEVING',
      stageLabel: '正在检索官方 FAQ 与参会指南...',
      intent: 'RAG_QA',
      isRefusal: false,
      answer: '现场参会请携带 **本人有效身份证件**，并在“个人中心 → 我的报名”出示入场二维码，经现场工作人员核验后即可领取参会胸牌。',
      resources: [SAMPLE_RESOURCES.faqCheckin],
      actionCards: [],
      suggestReason: null,
    }
  }

  // 匹配后台新沉淀的自定义 FAQ，让用户直观验证“知识回灌飞轮”。
  const matchedFaq = store.faqs.find(
    (f) => f.enabled && (q.includes(f.question.slice(0, 4).toLowerCase()) || f.question.toLowerCase().includes(q.slice(0, 4))),
  )
  if (matchedFaq) {
    matchedFaq.hitCount += 1
    return {
      stage: 'RETRIEVING',
      stageLabel: '正在检索官方 FAQ 知识库...',
      intent: 'RAG_QA',
      isRefusal: false,
      answer: matchedFaq.answer,
      resources: [
        {
          chunkId: matchedFaq.id,
          docId: matchedFaq.id,
          docTitle: `官方 FAQ · ${matchedFaq.question}`,
          sourceType: 'FAQ',
          locator: '官方常见问答',
          snippet: `问：${matchedFaq.question}\n答：${matchedFaq.answer}`,
          score: 0.94,
          pageNum: null,
        },
      ],
      actionCards: [],
      suggestReason: null,
    }
  }

  if (q.includes('天气') || q.includes('机票') || q.includes('写代码')) {
    return {
      stage: 'RETRIEVING',
      stageLabel: '正在执行安全护栏与相关性检查...',
      intent: 'GUARDRAIL_REJECT',
      isRefusal: true,
      answer: '抱歉，我仅负责解答西湖论剑数字安全大会相关的议程、票务、资料与报名问题，暂时无法回答与大会无关的话题。',
      resources: [],
      actionCards: [],
      suggestReason: null,
    }
  }

  return {
    stage: 'RETRIEVING',
    stageLabel: '正在检索大会文档与 FAQ 知识库...',
    intent: 'RAG_QA',
    isRefusal: true,
    answer:
      '抱歉，在当前大会知识库中未检索到足够可靠的依据来回答该问题。为了避免误导您，我不会凭空猜测；您可以换个问法，或提交人工工单由会务专员核实。',
    resources: [],
    actionCards: [],
    suggestReason: null,
  }
}

function writeSse(res: Res, event: string, data: unknown): void {
  res.write(`event: ${event}\ndata: ${JSON.stringify(data)}\n\n`)
}

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

/**
 * Vite 开发期客服 Mock 中间件插件：拦截 `/api/cs/**`，提供真实 HTTP 状态码、
 * 统一 ApiErrorResponse 以及原生 SSE 逐字推流与断连中断支持。
 */
export function csMockPlugin(): Plugin {
  let store: CsMockStore = createInitialCsStore()

  return {
    name: 'cs-preview-mock',
    apply: 'serve',
    configureServer(server) {
      server.middlewares.use('/api/cs', async (req, res, next) => {
        const url = new URL(req.url || '/', 'http://localhost')
        const pathname = url.pathname
        const method = req.method || 'GET'

        // 0. 仅预览壳使用的内存数据重置入口。
        if (method === 'POST' && pathname === '/preview/reset') {
          store = createInitialCsStore()
          sendJson(res, 200, { reset: true })
          return
        }

        // ==================== B 端管理接口 (/admin/**) ====================
        if (pathname.startsWith('/admin/')) {
          if (method === 'GET' && pathname === '/admin/tickets') {
            const status = url.searchParams.get('status') || ''
            const category = url.searchParams.get('category') || ''
            const items = store.tickets
              .filter((t) => (!status || t.status === status) && (!category || t.category === category))
              .sort((a, b) => {
                if (a.status === 'OPEN' && b.status !== 'OPEN') return -1
                if (a.status !== 'OPEN' && b.status === 'OPEN') return 1
                return b.updatedAt.localeCompare(a.updatedAt)
              })
            sendJson(res, 200, items)
            return
          }

          const adminTicketMatch = pathname.match(/^\/admin\/tickets\/([^/]+)(?:\/(reply|close))?$/)
          if (adminTicketMatch) {
            const [, ticketId, action] = adminTicketMatch
            const ticket = store.tickets.find((t) => t.id === ticketId)
            if (!ticket) {
              sendError(res, 404, 'NOT_FOUND', '工单不存在')
              return
            }
            if (method === 'GET' && !action) {
              const aiMessages = ticket.sessionId ? (store.messagesBySession[ticket.sessionId] ?? []) : []
              const ticketMessages = store.ticketMessagesByTicket[ticket.id] ?? []
              sendJson(res, 200, { ticket, aiMessages, ticketMessages })
              return
            }
            if (method === 'POST' && action === 'reply') {
              if (ticket.status === 'CLOSED') {
                sendError(res, 409, 'CONFLICT', '该工单已关闭，无法继续回复')
                return
              }
              const body = await readJsonBody(req)
              const content = typeof body.content === 'string' ? body.content.trim() : ''
              if (!content) {
                sendError(res, 400, 'VALIDATION_FAILED', '回复内容不能为空', { content: '请输入官方回复内容' })
                return
              }
              const msg = {
                id: `tmsg-${crypto.randomUUID().slice(0, 8)}`,
                ticketId: ticket.id,
                senderRole: 'ADMIN' as const,
                senderName: '会务客服 · 林专员',
                content,
                createdAt: nowIso(),
              }
              store.ticketMessagesByTicket[ticket.id] = [...(store.ticketMessagesByTicket[ticket.id] ?? []), msg]
              ticket.status = 'REPLIED'
              ticket.userUnread = true
              ticket.updatedAt = msg.createdAt
              sendJson(res, 201, msg)
              return
            }
            if (method === 'POST' && action === 'close') {
              if (ticket.status === 'CLOSED') {
                sendError(res, 409, 'CONFLICT', '工单已经是关闭状态')
                return
              }
              const now = nowIso()
              ticket.status = 'CLOSED'
              ticket.closedAt = now
              ticket.updatedAt = now
              sendJson(res, 200, ticket)
              return
            }
          }

          if (method === 'GET' && pathname === '/admin/documents') {
            sendJson(res, 200, store.documents)
            return
          }

          if (method === 'POST' && pathname === '/admin/documents') {
            const raw = await readRawBody(req)
            const filenameMatch = raw.match(/filename="([^"]+)"/)
            const filename = filenameMatch?.[1] || `大会补充资料_${store.documents.length + 1}.pdf`
            const lower = filename.toLowerCase()
            const fileType = lower.endsWith('.md') ? 'MARKDOWN' : lower.endsWith('.txt') ? 'TXT' : 'PDF'
            const now = nowIso()
            const doc: CsKnowledgeDocument = {
              id: `doc-${crypto.randomUUID().slice(0, 8)}`,
              title: filename,
              fileType,
              indexingStatus: 'PENDING',
              errorMessage: null,
              chunkCount: 0,
              enabled: true,
              createdAt: now,
              updatedAt: now,
            }
            store.documents.unshift(doc)
            store.chunksByDoc[doc.id] = []

            // 模拟异步解析队列：PENDING -> INDEXING -> READY。
            setTimeout(() => {
              const target = store.documents.find((d) => d.id === doc.id)
              if (target) {
                target.indexingStatus = 'INDEXING'
                target.updatedAt = nowIso()
              }
            }, 600)
            setTimeout(() => {
              const target = store.documents.find((d) => d.id === doc.id)
              if (target) {
                target.indexingStatus = 'READY'
                target.chunkCount = 4
                target.updatedAt = nowIso()
                store.chunksByDoc[doc.id] = [
                  {
                    id: `chunk-${doc.id}-p1`,
                    documentId: doc.id,
                    chunkLevel: 'PARENT',
                    parentId: null,
                    position: 1,
                    content: `【${filename}】完整章节父块示例：包含大会组织说明、适用范围与执行细则，供检索命中子块后回查完整上下文。`,
                    locator: fileType === 'PDF' ? '第 1 页 · 概述' : '第 1 节 · 概述',
                    pageNum: fileType === 'PDF' ? 1 : null,
                    hitCount: 0,
                  },
                  {
                    id: `chunk-${doc.id}-c1`,
                    documentId: doc.id,
                    chunkLevel: 'CHILD',
                    parentId: `chunk-${doc.id}-p1`,
                    position: 2,
                    content: `【${filename}】检索子块 1：已自动完成文档解析与向量入库，可直接被混合检索召回。`,
                    locator: fileType === 'PDF' ? '第 1 页 · 概述' : '第 1 节 · 概述',
                    pageNum: fileType === 'PDF' ? 1 : null,
                    hitCount: 0,
                  },
                ]
              }
            }, 2000)

            sendJson(res, 202, doc)
            return
          }

          const docChunksMatch = pathname.match(/^\/admin\/documents\/([^/]+)\/chunks$/)
          if (method === 'GET' && docChunksMatch) {
            const docId = docChunksMatch[1]
            sendJson(res, 200, store.chunksByDoc[docId] ?? [])
            return
          }

          const docItemMatch = pathname.match(/^\/admin\/documents\/([^/]+)$/)
          if (docItemMatch) {
            const docId = docItemMatch[1]
            const idx = store.documents.findIndex((d) => d.id === docId)
            if (idx < 0) {
              sendError(res, 404, 'NOT_FOUND', '文档不存在')
              return
            }
            if (method === 'PATCH') {
              const body = await readJsonBody(req)
              if (typeof body.enabled === 'boolean') {
                store.documents[idx].enabled = body.enabled
                store.documents[idx].updatedAt = nowIso()
              }
              sendJson(res, 200, store.documents[idx])
              return
            }
            if (method === 'DELETE') {
              store.documents.splice(idx, 1)
              delete store.chunksByDoc[docId]
              sendNoContent(res)
              return
            }
          }

          if (method === 'GET' && pathname === '/admin/faqs') {
            sendJson(res, 200, store.faqs)
            return
          }

          if (method === 'POST' && pathname === '/admin/faqs') {
            const body = await readJsonBody(req)
            const question = typeof body.question === 'string' ? body.question.trim() : ''
            const answer = typeof body.answer === 'string' ? body.answer.trim() : ''
            const errors: Record<string, string> = {}
            if (!question) errors.question = '请填写标准问题'
            if (!answer) errors.answer = '请填写官方标准答复'
            if (Object.keys(errors).length) {
              sendError(res, 400, 'VALIDATION_FAILED', Object.values(errors)[0], errors)
              return
            }
            const now = nowIso()
            const faq = {
              id: `faq-${crypto.randomUUID().slice(0, 8)}`,
              question,
              answer,
              sourceTicketId: typeof body.sourceTicketId === 'string' ? body.sourceTicketId : null,
              sourceMessageId: typeof body.sourceMessageId === 'string' ? body.sourceMessageId : null,
              enabled: true,
              hitCount: 0,
              createdAt: now,
              updatedAt: now,
            }
            store.faqs.unshift(faq)
            if (typeof body.sourceMessageId === 'string') {
              const u = store.unsolved.find((item) => item.messageId === body.sourceMessageId)
              if (u) u.distilledFaqId = faq.id
            }
            sendJson(res, 201, faq)
            return
          }

          const faqItemMatch = pathname.match(/^\/admin\/faqs\/([^/]+)$/)
          if (faqItemMatch) {
            const faqId = faqItemMatch[1]
            const idx = store.faqs.findIndex((f) => f.id === faqId)
            if (idx < 0) {
              sendError(res, 404, 'NOT_FOUND', 'FAQ 不存在')
              return
            }
            if (method === 'PATCH') {
              const body = await readJsonBody(req)
              if (typeof body.question === 'string') store.faqs[idx].question = body.question.trim()
              if (typeof body.answer === 'string') store.faqs[idx].answer = body.answer.trim()
              if (typeof body.enabled === 'boolean') store.faqs[idx].enabled = body.enabled
              store.faqs[idx].updatedAt = nowIso()
              sendJson(res, 200, store.faqs[idx])
              return
            }
            if (method === 'DELETE') {
              store.faqs.splice(idx, 1)
              sendNoContent(res)
              return
            }
          }

          if (method === 'GET' && pathname === '/admin/insights/overview') {
            const allMsgs = Object.values(store.messagesBySession).flat()
            const userMsgs = allMsgs.filter((m) => m.role === 'USER')
            const aiMsgs = allMsgs.filter((m) => m.role === 'ASSISTANT' && m.id !== 'msg-init-welcome')
            const refusals = aiMsgs.filter((m) => m.isRefusal).length
            const likes = aiMsgs.filter((m) => m.myFeedback?.rating === 'LIKE').length + 14
            const dislikes = aiMsgs.filter((m) => m.myFeedback?.rating === 'DISLIKE').length + 2
            const totalSessions = Math.max(store.sessions.length + 16, 1)
            const escalatedSessions = new Set(store.tickets.map((t) => t.sessionId).filter(Boolean)).size + 2
            const totalQueries = Math.max(userMsgs.length + 42, 1)
            const intentDistribution: Record<CsIntent, number> = {
              RAG_QA: 26 + aiMsgs.filter((m) => m.intent === 'RAG_QA').length,
              TOOL_QUERY: 11 + aiMsgs.filter((m) => m.intent === 'TOOL_QUERY').length,
              ESCALATE_SUGGEST: 4 + aiMsgs.filter((m) => m.intent === 'ESCALATE_SUGGEST').length,
              GUARDRAIL_REJECT: 3 + aiMsgs.filter((m) => m.intent === 'GUARDRAIL_REJECT').length,
            }
            sendJson(res, 200, {
              days: Number(url.searchParams.get('days') || 7),
              totalSessions,
              totalQueries,
              estimatedFcr: Number(((totalSessions - escalatedSessions) / totalSessions).toFixed(3)),
              escalationRate: Number((escalatedSessions / totalSessions).toFixed(3)),
              refusalRate: Number(((refusals + 3) / totalQueries).toFixed(3)),
              satisfactionRate: Number((likes / Math.max(likes + dislikes, 1)).toFixed(3)),
              avgLatencyMs: 1420,
              intentDistribution,
            })
            return
          }

          if (method === 'GET' && pathname === '/admin/insights/unsolved') {
            const type = url.searchParams.get('type')
            const items = type ? store.unsolved.filter((u) => u.type === type) : store.unsolved
            sendJson(res, 200, items)
            return
          }

          next()
          return
        }

        // ==================== C 端用户接口（需模拟登录态） ====================
        if (!isUserAuthorized(req)) {
          sendError(res, 401, 'UNAUTHORIZED', '请先登录后再使用大会智能客服')
          return
        }

        if (method === 'POST' && pathname === '/chat/stream') {
          let body: Record<string, unknown>
          try {
            body = await readJsonBody(req)
          } catch {
            sendError(res, 400, 'VALIDATION_FAILED', '请求格式不正确')
            return
          }
          const messageText = typeof body.message === 'string' ? body.message.trim() : ''
          if (!messageText) {
            sendError(res, 400, 'VALIDATION_FAILED', '问题不能为空', { message: '请输入您想咨询的问题' })
            return
          }
          if (messageText.length > 2000) {
            sendError(res, 400, 'VALIDATION_FAILED', '问题过长，请控制在 2000 字以内', { message: '请控制在 2000 字以内' })
            return
          }

          // 1. 解析或新建会话；已转人工工单的会话锁定为只读，防止继续向 AI 发送造成串台。
          let sessionId = typeof body.sessionId === 'string' && body.sessionId ? body.sessionId : ''
          let session = store.sessions.find((s) => s.id === sessionId)
          if (session && session.status === 'ESCALATED') {
            sendError(res, 409, 'CONFLICT', '本对话已转人工工单，请在「我的工单」跟进或开启新对话')
            return
          }
          if (!session) {
            sessionId = `sess-${crypto.randomUUID().slice(0, 8)}`
            session = {
              id: sessionId,
              title: messageText.slice(0, 24),
              status: 'ACTIVE',
              ticketId: null,
              ticketNo: null,
              consecutiveRefusals: 0,
              updatedAt: nowIso(),
            }
            store.sessions.unshift(session)
            store.messagesBySession[sessionId] = []
          }

          const tid = traceId()
          const userMsgId = `msg-u-${crypto.randomUUID().slice(0, 8)}`
          const assistantMsgId = `msg-a-${crypto.randomUUID().slice(0, 8)}`
          const userMsg: CsMessage = {
            id: userMsgId,
            sessionId,
            role: 'USER',
            content: messageText,
            createdAt: nowIso(),
          }
          store.messagesBySession[sessionId] = [...(store.messagesBySession[sessionId] ?? []), userMsg]

          // 2. 开启真实 SSE 流并监听客户端 AbortController 断开。
          res.statusCode = 200
          res.setHeader('Content-Type', 'text/event-stream; charset=utf-8')
          res.setHeader('Cache-Control', 'no-cache')
          res.setHeader('Connection', 'keep-alive')
          res.setHeader('X-Accel-Buffering', 'no')
          res.setHeader('X-Trace-Id', tid)

          let aborted = false
          req.on('close', () => {
            aborted = true
          })

          writeSse(res, 'meta', { sessionId, userMessageId: userMsgId, assistantMessageId: assistantMsgId, traceId: tid })

          const scenario = pickScenario(messageText, store)
          writeSse(res, 'status', { stage: scenario.stage, label: scenario.stageLabel })
          await sleep(550)
          if (aborted) {
            res.end()
            return
          }

          writeSse(res, 'status', { stage: 'GENERATING', label: '正在组织答复...' })
          let generated = ''
          const chars = Array.from(scenario.answer)
          for (let i = 0; i < chars.length; i += 3) {
            if (aborted) break
            const chunk = chars.slice(i, i + 3).join('')
            generated += chunk
            writeSse(res, 'delta', { text: chunk })
            await sleep(45)
          }

          if (scenario.isRefusal) {
            session.consecutiveRefusals += 1
          } else {
            session.consecutiveRefusals = 0
          }
          session.updatedAt = nowIso()

          const autoEscalate =
            scenario.suggestReason !== null
              ? { suggested: true, reason: scenario.suggestReason }
              : session.consecutiveRefusals >= 2
                ? { suggested: true, reason: 'CONSECUTIVE_REFUSAL' as const }
                : { suggested: false, reason: null }

          const assistantMsg: CsMessage = {
            id: assistantMsgId,
            sessionId,
            role: 'ASSISTANT',
            content: generated || '（已停止生成）',
            intent: scenario.intent,
            isRefusal: scenario.isRefusal,
            retrieverResources: aborted ? [] : scenario.resources,
            actionCards: aborted ? [] : scenario.actionCards,
            suggestTicket: aborted ? { suggested: false, reason: null } : autoEscalate,
            traceId: tid,
            createdAt: nowIso(),
          }
          store.messagesBySession[sessionId].push(assistantMsg)

          if (!aborted && scenario.isRefusal) {
            store.unsolved.unshift({
              id: `unsolved-${crypto.randomUUID().slice(0, 8)}`,
              messageId: assistantMsgId,
              type: 'REFUSAL',
              question: messageText,
              answer: scenario.answer,
              comment: null,
              traceId: tid,
              createdAt: nowIso(),
              distilledFaqId: null,
            })
          }

          if (!aborted) {
            writeSse(res, 'message_end', {
              messageId: assistantMsgId,
              intent: scenario.intent,
              isRefusal: scenario.isRefusal,
              retrieverResources: scenario.resources,
              actionCards: scenario.actionCards,
              suggestTicket: autoEscalate,
              usage: { promptTokens: 486, completionTokens: generated.length, latencyMs: 1380 },
            })
          }
          res.end()
          return
        }

        if (method === 'GET' && pathname === '/sessions') {
          const sorted = [...store.sessions].sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
          sendJson(res, 200, sorted)
          return
        }

        const sessionMsgsMatch = pathname.match(/^\/sessions\/([^/]+)\/messages$/)
        if (method === 'GET' && sessionMsgsMatch) {
          const sid = sessionMsgsMatch[1]
          sendJson(res, 200, store.messagesBySession[sid] ?? [])
          return
        }

        const feedbackMatch = pathname.match(/^\/messages\/([^/]+)\/feedback$/)
        if (method === 'PUT' && feedbackMatch) {
          const msgId = feedbackMatch[1]
          const body = await readJsonBody(req)
          const rating = body.rating as CsFeedbackRating
          const comment = typeof body.comment === 'string' && body.comment.trim() ? body.comment.trim() : null
          const allMsgs = Object.values(store.messagesBySession).flat()
          const target = allMsgs.find((m) => m.id === msgId)
          if (!target) {
            sendError(res, 404, 'NOT_FOUND', '消息不存在')
            return
          }
          const feedback = { rating, comment, updatedAt: nowIso() }
          target.myFeedback = feedback
          if (rating === 'DISLIKE') {
            const sessionMsgs = store.messagesBySession[target.sessionId] ?? []
            const idx = sessionMsgs.findIndex((m) => m.id === msgId)
            const prevUser = idx > 0 ? sessionMsgs[idx - 1] : null
            if (!store.unsolved.some((u) => u.messageId === msgId && u.type === 'DISLIKE')) {
              store.unsolved.unshift({
                id: `unsolved-${crypto.randomUUID().slice(0, 8)}`,
                messageId: msgId,
                type: 'DISLIKE',
                question: prevUser?.content ?? '（用户提问）',
                answer: target.content,
                comment,
                traceId: target.traceId ?? null,
                createdAt: nowIso(),
                distilledFaqId: null,
              })
            }
          }
          sendJson(res, 200, { feedback, suggestTicket: rating === 'DISLIKE' })
          return
        }

        if (method === 'GET' && pathname === '/tickets/unread-count') {
          const unreadCount = store.tickets.filter((t) => t.userUnread).length
          sendJson(res, 200, { unreadCount })
          return
        }

        if (method === 'POST' && pathname === '/tickets/draft') {
          const body = await readJsonBody(req)
          const sid = typeof body.sessionId === 'string' ? body.sessionId : ''
          const targetSession = store.sessions.find((s) => s.id === sid)
          if (targetSession && targetSession.status === 'ESCALATED') {
            sendError(res, 409, 'CONFLICT', '该对话已提交过人工工单，请前往「我的工单」跟进')
            return
          }
          const msgs = sid ? (store.messagesBySession[sid] ?? []) : []
          const lastUser = [...msgs].reverse().find((m) => m.role === 'USER')?.content ?? '大会参会咨询'
          const category: CsTicketCategory =
            lastUser.includes('票') || lastUser.includes('支付') || lastUser.includes('扣款') || lastUser.includes('订单')
              ? 'TICKET_PAYMENT'
              : lastUser.includes('报名')
                ? 'REGISTRATION'
                : lastUser.includes('活动') || lastUser.includes('日程')
                  ? 'SCHEDULE'
                  : 'OTHER'
          sendJson(res, 200, {
            title: lastUser.slice(0, 32),
            category,
            aiSummary: `用户最近咨询：“${lastUser}”。AI 在当前会话中已尝试检索/核对实时信息，因涉及人工审核或知识库盲区转入人工工单跟进。`,
          })
          return
        }

        if (method === 'GET' && pathname === '/tickets') {
          const items = [...store.tickets].sort((a, b) => b.updatedAt.localeCompare(a.updatedAt))
          const unreadCount = items.filter((t) => t.userUnread).length
          sendJson(res, 200, { unreadCount, items })
          return
        }

        if (method === 'POST' && pathname === '/tickets') {
          const body = (await readJsonBody(req)) as unknown as Partial<CsTicketCreateRequest>
          const title = typeof body.title === 'string' ? body.title.trim() : ''
          const content = typeof body.content === 'string' ? body.content.trim() : ''
          const errors: Record<string, string> = {}
          if (!title) errors.title = '请填写工单标题'
          if (!content) errors.content = '请补充您的问题描述'
          if (Object.keys(errors).length) {
            sendError(res, 400, 'VALIDATION_FAILED', Object.values(errors)[0], errors)
            return
          }
          const sid = typeof body.sessionId === 'string' && body.sessionId.trim() ? body.sessionId.trim() : ''
          if (!sid) {
            sendError(res, 400, 'VALIDATION_FAILED', '工单必须关联原 AI 对话会话', { sessionId: '请先在大会助手对话中转人工' })
            return
          }
          const targetSession = store.sessions.find((s) => s.id === sid)
          if (targetSession && targetSession.status === 'ESCALATED') {
            sendError(res, 409, 'CONFLICT', '该对话已提交过人工工单，请勿重复提交')
            return
          }
          const now = nowIso()
          const seq = String(store.nextTicketSeq++).padStart(3, '0')
          const ticket: CsTicketSummary = {
            id: `tk-${crypto.randomUUID().slice(0, 8)}`,
            ticketNo: `TK-20261222-${seq}`,
            userId: 'u-demo-01',
            username: '参会者张明',
            sessionId: sid,
            title,
            category: body.category ?? 'OTHER',
            aiSummary: typeof body.aiSummary === 'string' && body.aiSummary.trim() ? body.aiSummary.trim() : '用户主动提交人工工单。',
            status: 'OPEN',
            userUnread: false,
            createdAt: now,
            updatedAt: now,
            closedAt: null,
          }
          if (targetSession) {
            targetSession.status = 'ESCALATED'
            targetSession.ticketId = ticket.id
            targetSession.ticketNo = ticket.ticketNo
            targetSession.updatedAt = now
          }
          store.tickets.unshift(ticket)
          store.ticketMessagesByTicket[ticket.id] = [
            {
              id: `tmsg-${crypto.randomUUID().slice(0, 8)}`,
              ticketId: ticket.id,
              senderRole: 'USER',
              senderName: '参会者张明',
              content,
              createdAt: now,
            },
          ]
          sendJson(res, 201, ticket)
          return
        }

        const userTicketMatch = pathname.match(/^\/tickets\/([^/]+)(?:\/(messages|close))?$/)
        if (userTicketMatch) {
          const [, ticketId, action] = userTicketMatch
          const ticket = store.tickets.find((t) => t.id === ticketId)
          if (!ticket) {
            sendError(res, 404, 'NOT_FOUND', '工单不存在')
            return
          }
          if (method === 'GET' && !action) {
            ticket.userUnread = false
            const aiMessages = ticket.sessionId ? (store.messagesBySession[ticket.sessionId] ?? []) : []
            const ticketMessages = store.ticketMessagesByTicket[ticket.id] ?? []
            sendJson(res, 200, { ticket, aiMessages, ticketMessages })
            return
          }
          if (method === 'POST' && action === 'messages') {
            if (ticket.status === 'CLOSED') {
              sendError(res, 409, 'CONFLICT', '该工单已关闭，无法继续追问')
              return
            }
            const body = await readJsonBody(req)
            const content = typeof body.content === 'string' ? body.content.trim() : ''
            if (!content) {
              sendError(res, 400, 'VALIDATION_FAILED', '留言内容不能为空', { content: '请输入追问内容' })
              return
            }
            const msg = {
              id: `tmsg-${crypto.randomUUID().slice(0, 8)}`,
              ticketId: ticket.id,
              senderRole: 'USER' as const,
              senderName: '参会者张明',
              content,
              createdAt: nowIso(),
            }
            store.ticketMessagesByTicket[ticket.id] = [...(store.ticketMessagesByTicket[ticket.id] ?? []), msg]
            ticket.status = 'OPEN'
            ticket.updatedAt = msg.createdAt
            sendJson(res, 201, msg)
            return
          }
          if (method === 'POST' && action === 'close') {
            if (ticket.status === 'CLOSED') {
              sendError(res, 409, 'CONFLICT', '该工单已关闭')
              return
            }
            const now = nowIso()
            ticket.status = 'CLOSED'
            ticket.closedAt = now
            ticket.updatedAt = now
            sendJson(res, 200, ticket)
            return
          }
        }

        const previewUrlMatch = pathname.match(/^\/documents\/([^/]+)\/preview-url$/)
        if (method === 'GET' && previewUrlMatch) {
          const docId = previewUrlMatch[1]
          const doc = store.documents.find((d) => d.id === docId)
          if (!doc) {
            sendError(res, 404, 'NOT_FOUND', '文档不存在')
            return
          }
          sendJson(res, 200, {
            url: `https://www.gcsis.cn/?previewDoc=${encodeURIComponent(doc.title)}`,
            expiresIn: 300,
          })
          return
        }

        next()
      })
    },
  }
}
