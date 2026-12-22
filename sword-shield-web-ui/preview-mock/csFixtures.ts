import type {
  CsFaqItem,
  CsKnowledgeChunk,
  CsKnowledgeDocument,
  CsMessage,
  CsRetrieverResource,
  CsSessionSummary,
  CsTicketMessage,
  CsTicketSummary,
  CsUnsolvedItem,
} from '../src/features/cs/types'

export interface CsMockStore {
  sessions: CsSessionSummary[]
  messagesBySession: Record<string, CsMessage[]>
  tickets: CsTicketSummary[]
  ticketMessagesByTicket: Record<string, CsTicketMessage[]>
  documents: CsKnowledgeDocument[]
  chunksByDoc: Record<string, CsKnowledgeChunk[]>
  faqs: CsFaqItem[]
  unsolved: CsUnsolvedItem[]
  nextTicketSeq: number
}

export const SAMPLE_RESOURCES = {
  refundRule: {
    chunkId: 'chunk-md-02',
    docId: 'doc-md-ticket',
    docTitle: '票务权益与退改发票规则.md',
    sourceType: 'MARKDOWN',
    locator: '票务规则 > 3. 退改与电子发票',
    snippet:
      'VIP 通票（¥1280）含主论坛、全部分论坛、大会午餐与资料包。开会前 48 小时以上可在“我的订单”自助申请全额退款；开会前 48 小时内不支持线上直接退票，如有特殊情况需提交人工工单审核。电子普通/专用发票在支付成功后 7 个工作日内于订单页开具。',
    score: 0.93,
    pageNum: null,
  } satisfies CsRetrieverResource,
  whitepaperData: {
    chunkId: 'chunk-pdf-14',
    docId: 'doc-pdf-whitepaper',
    docTitle: '2025企业数据资源入表实践白皮书.pdf',
    sourceType: 'PDF',
    locator: '第 14 页 · 3.2 数据资产合规确权路径',
    snippet:
      '白皮书建议企业按“盘点分类 → 合规确权 → 成本归集 → 安全防护 → 财务入表”五步推进数据资源入表。其中必须先完成数据分类分级与隐私脱敏审计，避免将未经授权采集的个人信息资产错误计入无形资产。',
    score: 0.91,
    pageNum: 14,
  } satisfies CsRetrieverResource,
  faqCheckin: {
    chunkId: 'faq-01',
    docId: 'faq-01',
    docTitle: '官方 FAQ · 现场签到与入场凭证',
    sourceType: 'FAQ',
    locator: '官方常见问答',
    snippet:
      '问：现场参会需要带什么证件签到？\n答：请携带本人有效身份证件，并在平台“个人中心 → 我的报名”中出示入场二维码，工作人员扫码核验后领取参会胸牌。',
    score: 0.95,
    pageNum: null,
  } satisfies CsRetrieverResource,
}

/** 生成一套全新的西湖论剑大会演示初始数据，供首次启动与“重置演示数据”复用。 */
export function createInitialCsStore(): CsMockStore {
  const sessionInitId = 'sess-init-001'
  const sessionTicketId = 'sess-ticket-001'
  const ticketId = 'tk-init-001'

  return {
    nextTicketSeq: 2,
    sessions: [
      {
        id: sessionInitId,
        title: 'VIP 通票权益与退票规则咨询',
        status: 'ACTIVE',
        ticketId: null,
        ticketNo: null,
        consecutiveRefusals: 0,
        updatedAt: '2026-12-22T09:10:00+08:00',
      },
      {
        id: sessionTicketId,
        title: '支付成功后订单仍显示待支付',
        status: 'ESCALATED',
        ticketId,
        ticketNo: 'TK-20261222-001',
        consecutiveRefusals: 0,
        updatedAt: '2026-12-22T08:45:00+08:00',
      },
    ],
    messagesBySession: {
      [sessionInitId]: [
        {
          id: 'msg-init-welcome',
          sessionId: sessionInitId,
          role: 'ASSISTANT',
          content:
            '您好！我是西湖论剑大会智能客服，可以为您解答大会白皮书、票务退改规则、实时活动余票及本人报名与订单状态。您可以直接点选下方推荐问题体验全链路交互。',
          intent: 'RAG_QA',
          isRefusal: false,
          retrieverResources: [],
          actionCards: [],
          createdAt: '2026-12-22T09:00:00+08:00',
        },
      ],
      [sessionTicketId]: [
        {
          id: 'msg-tk-u1',
          sessionId: sessionTicketId,
          role: 'USER',
          content: '查一下我刚买的 VIP 通票订单状态',
          createdAt: '2026-12-22T08:40:00+08:00',
        },
        {
          id: 'msg-tk-a1',
          sessionId: sessionTicketId,
          role: 'ASSISTANT',
          content: '为您查到订单 **ORD202612220088**（西湖论剑大会 · VIP 通票，¥1280），当前状态为 **CREATED（待支付）**。',
          intent: 'TOOL_QUERY',
          isRefusal: false,
          actionCards: [{ type: 'ORDER', id: 'ORD202612220088', title: '订单 ORD202612220088', subtitle: 'VIP 通票 · 待支付' }],
          createdAt: '2026-12-22T08:40:04+08:00',
        },
        {
          id: 'msg-tk-u2',
          sessionId: sessionTicketId,
          role: 'USER',
          content: '我微信已经扣款了怎么还是待支付？帮我转人工核对',
          createdAt: '2026-12-22T08:42:00+08:00',
        },
        {
          id: 'msg-tk-a2',
          sessionId: sessionTicketId,
          role: 'ASSISTANT',
          content: '涉及已扣款但订单状态未更新的支付异常问题，AI 无法直接修改订单状态，建议您立即提交人工工单，由财务与会务专员核对支付回调流水。',
          intent: 'ESCALATE_SUGGEST',
          isRefusal: false,
          suggestTicket: { suggested: true, reason: 'PAYMENT_DISPUTE' },
          createdAt: '2026-12-22T08:42:03+08:00',
        },
      ],
    },
    tickets: [
      {
        id: ticketId,
        ticketNo: 'TK-20261222-001',
        userId: 'u-demo-01',
        username: '参会者张明',
        sessionId: sessionTicketId,
        title: 'VIP 通票微信已扣款但订单仍显示待支付',
        category: 'TICKET_PAYMENT',
        aiSummary:
          '用户反馈已支付 ¥1280 VIP 通票但订单 ORD202612220088 仍处于 CREATED 状态。AI 已核对实时订单接口确认未回调，触发支付异常规则转人工核查回调流水。',
        status: 'OPEN',
        userUnread: false,
        createdAt: '2026-12-22T08:45:00+08:00',
        updatedAt: '2026-12-22T08:45:00+08:00',
        closedAt: null,
      },
    ],
    ticketMessagesByTicket: {
      [ticketId]: [
        {
          id: 'tmsg-001',
          ticketId,
          senderRole: 'USER',
          senderName: '参会者张明',
          content: '刚刚 08:39 微信付款成功，商户单号尾号 0088，麻烦帮忙确认一下状态。',
          createdAt: '2026-12-22T08:45:00+08:00',
        },
      ],
    },
    documents: [
      {
        id: 'doc-md-ticket',
        title: '票务权益与退改发票规则.md',
        fileType: 'MARKDOWN',
        indexingStatus: 'READY',
        errorMessage: null,
        chunkCount: 6,
        enabled: true,
        createdAt: '2026-12-20T10:00:00+08:00',
        updatedAt: '2026-12-20T10:02:00+08:00',
      },
      {
        id: 'doc-pdf-whitepaper',
        title: '2025企业数据资源入表实践白皮书.pdf',
        fileType: 'PDF',
        indexingStatus: 'READY',
        errorMessage: null,
        chunkCount: 24,
        enabled: true,
        createdAt: '2026-12-21T14:20:00+08:00',
        updatedAt: '2026-12-21T14:21:15+08:00',
      },
      {
        id: 'doc-md-guide',
        title: '杭州国际博览中心交通与参会手册.md',
        fileType: 'MARKDOWN',
        indexingStatus: 'READY',
        errorMessage: null,
        chunkCount: 8,
        enabled: true,
        createdAt: '2026-12-21T16:00:00+08:00',
        updatedAt: '2026-12-21T16:00:30+08:00',
      },
    ],
    chunksByDoc: {
      'doc-md-ticket': [
        {
          id: 'chunk-md-p1',
          documentId: 'doc-md-ticket',
          chunkLevel: 'PARENT',
          parentId: null,
          position: 1,
          content:
            '## 3. 退改与电子发票\nVIP 通票（¥1280）含主论坛、全部分论坛、大会午餐与资料包。开会前 48 小时以上可在“我的订单”自助申请全额退款；开会前 48 小时内不支持线上直接退票，如有特殊情况需提交人工工单审核。电子普通/专用发票在支付成功后 7 个工作日内于订单页开具。',
          locator: '票务规则 > 3. 退改与电子发票',
          pageNum: null,
          hitCount: 19,
        },
        {
          id: 'chunk-md-02',
          documentId: 'doc-md-ticket',
          chunkLevel: 'CHILD',
          parentId: 'chunk-md-p1',
          position: 2,
          content: SAMPLE_RESOURCES.refundRule.snippet,
          locator: '票务规则 > 3. 退改与电子发票',
          pageNum: null,
          hitCount: 19,
        },
      ],
      'doc-pdf-whitepaper': [
        {
          id: 'chunk-pdf-p14',
          documentId: 'doc-pdf-whitepaper',
          chunkLevel: 'PARENT',
          parentId: null,
          position: 14,
          content:
            '3.2 数据资产合规确权路径：企业在开展数据资源入表时，应先建立全量数据目录与分类分级机制，随后按“盘点分类 → 合规确权 → 成本归集 → 安全防护 → 财务入表”五步落地，并确保个人信息已完成脱敏与合法授权审计。',
          locator: '第 14 页 · 3.2 数据资产合规确权路径',
          pageNum: 14,
          hitCount: 12,
        },
        {
          id: 'chunk-pdf-14',
          documentId: 'doc-pdf-whitepaper',
          chunkLevel: 'CHILD',
          parentId: 'chunk-pdf-p14',
          position: 15,
          content: SAMPLE_RESOURCES.whitepaperData.snippet,
          locator: '第 14 页 · 3.2 数据资产合规确权路径',
          pageNum: 14,
          hitCount: 12,
        },
      ],
      'doc-md-guide': [
        {
          id: 'chunk-guide-01',
          documentId: 'doc-md-guide',
          chunkLevel: 'CHILD',
          parentId: null,
          position: 1,
          content: '地铁 6 号线博览中心站 D 口出站步行约 5 分钟即可抵达大会主入口；会场地下停车库 B2 层对 VIP 参会者提供当日免费停车券。',
          locator: '会场指南 > 1. 交通与停车',
          pageNum: null,
          hitCount: 9,
        },
      ],
    },
    faqs: [
      {
        id: 'faq-01',
        question: '现场参会需要带什么证件签到？',
        answer: '请携带本人有效身份证件，并在平台“个人中心 → 我的报名”中出示入场二维码，工作人员扫码核验后领取参会胸牌。',
        sourceTicketId: null,
        sourceMessageId: null,
        enabled: true,
        hitCount: 27,
        createdAt: '2026-12-19T11:00:00+08:00',
        updatedAt: '2026-12-19T11:00:00+08:00',
      },
      {
        id: 'faq-02',
        question: '嘉宾演讲 PPT 在哪里下载？',
        answer: '登录平台后点击顶部导航「服务 → 资料下载」，即可按主讲人或场次查看已授权公开的嘉宾 PPT 并获取下载链接。',
        sourceTicketId: null,
        sourceMessageId: null,
        enabled: true,
        hitCount: 15,
        createdAt: '2026-12-20T09:30:00+08:00',
        updatedAt: '2026-12-20T09:30:00+08:00',
      },
    ],
    unsolved: [
      {
        id: 'unsolved-01',
        messageId: 'msg-hist-refusal-01',
        type: 'REFUSAL',
        question: '大会现场是否提供行李寄存柜，收费标准是什么？',
        answer: '抱歉，当前大会知识库中暂未收录现场行李寄存及收费说明，建议提交人工工单向会务组确认。',
        comment: null,
        traceId: 'tr-mock-90a1b2',
        createdAt: '2026-12-21T18:12:00+08:00',
        distilledFaqId: null,
      },
      {
        id: 'unsolved-02',
        messageId: 'msg-hist-dislike-01',
        type: 'DISLIKE',
        question: '团体购买 10 张以上分论坛通行证有没有折扣？',
        answer: '目前平台展示了标准票价（AI 安全分论坛通行证 ¥399），暂未查到团体折扣方案。',
        comment: '没有说明团体票联系渠道',
        traceId: 'tr-mock-77c3d4',
        createdAt: '2026-12-22T09:05:00+08:00',
        distilledFaqId: null,
      },
    ],
  }
}
