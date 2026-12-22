<template>
  <div class="cs-msg-list">
    <div
      v-for="item in items"
      :key="item.id"
      class="cs-msg-row"
      :class="isRightAligned(item) ? 'is-right' : 'is-left'"
    >
      <div class="cs-msg-col">
        <div v-if="item.senderLabel || item.createdAt" class="cs-msg-meta">
          <span v-if="item.senderLabel" class="cs-msg-sender">{{ item.senderLabel }}</span>
          <span v-if="item.createdAt" class="cs-msg-time">{{ formatTime(item.createdAt, '') }}</span>
        </div>

        <div class="cs-bubble" :class="bubbleToneClass(item)">
          <div
            v-for="block in parseSafeBlocks(item.content)"
            :key="block.key"
            class="cs-block"
            :class="{ 'is-bullet': block.isBullet }"
          >
            <span v-if="block.isBullet" class="cs-bullet-dot" aria-hidden="true">·</span>
            <span>
              <template v-for="seg in block.segments" :key="seg.key">
                <strong v-if="seg.bold">{{ seg.text }}</strong>
                <template v-else>{{ seg.text }}</template>
              </template>
            </span>
          </div>
          <span v-if="item.streaming" class="cs-cursor" aria-hidden="true" />
        </div>

        <!-- Dify 式白盒参考来源胶囊（点击滑出原文抽屉） -->
        <div v-if="item.retrieverResources?.length" class="cs-sources">
          <span class="cs-sources-label">参考来源</span>
          <button
            v-for="res in item.retrieverResources"
            :key="res.chunkId"
            type="button"
            class="cs-source-chip"
            @click="emit('open-source', res)"
          >
            <Icon :name="sourceIcon(res.sourceType)" :size="13" />
            <span class="cs-source-title">{{ res.docTitle }}</span>
            <span v-if="res.locator" class="cs-source-loc">{{ res.locator }}</span>
          </button>
        </div>

        <!-- 业务跳转卡片（由前端 routeResolver 映射路由，不依赖后端拼 URL） -->
        <div v-if="item.actionCards?.length" class="cs-actions">
          <button
            v-for="card in item.actionCards"
            :key="`${card.type}-${card.id}`"
            type="button"
            class="cs-action-card"
            @click="emit('navigate', resolveActionCardPath(card), card)"
          >
            <span class="cs-action-icon">
              <Icon :name="cardIcon(card.type)" :size="16" />
            </span>
            <span class="cs-action-body">
              <strong class="cs-action-title">{{ card.title }}</strong>
              <span v-if="card.subtitle" class="cs-action-sub">{{ card.subtitle }}</span>
            </span>
            <span class="cs-action-cta">
              <span>{{ resolveActionCardCta(card.type) }}</span>
              <Icon name="arrow-right" :size="13" />
            </span>
          </button>
        </div>

        <!-- 渐进式转人工引导卡：若当前会话已提单，转为只读状态链接防止重复提交 -->
        <div v-if="!readonly && item.suggestTicket?.suggested" class="cs-escalate-card">
          <template v-if="lockedTicket">
            <div class="cs-escalate-text is-submitted">
              <Icon name="check-circle" :size="15" />
              <span>已转人工工单 {{ lockedTicket.ticketNo }}</span>
            </div>
            <el-button size="small" link type="primary" @click="emit('view-ticket', lockedTicket.id)">
              <span>查看进度</span>
              <Icon name="arrow-right" :size="13" />
            </el-button>
          </template>
          <template v-else>
            <div class="cs-escalate-text">
              <Icon name="alert-triangle" :size="15" />
              <span>{{ escalationLabel(item.suggestTicket.reason) }}</span>
            </div>
            <el-button size="small" type="primary" @click="emit('request-ticket', item.id)">
              提交人工工单
            </el-button>
          </template>
        </div>

        <!-- 助手消息点赞/点踩轻量图标条 -->
        <div
          v-if="!readonly && item.role === 'ASSISTANT' && !item.streaming && item.allowFeedback !== false"
          class="cs-feedback-bar"
        >
          <button
            type="button"
            class="cs-thumb-btn"
            :class="{ 'is-liked': item.myFeedback?.rating === 'LIKE' }"
            title="有帮助"
            aria-label="点赞这条回复"
            @click="emit('feedback', item.id, 'LIKE')"
          >
            <Icon name="thumbs-up" :size="15" />
          </button>
          <button
            type="button"
            class="cs-thumb-btn"
            :class="{ 'is-disliked': item.myFeedback?.rating === 'DISLIKE' }"
            title="没解决"
            aria-label="点踩这条回复"
            @click="emit('feedback', item.id, 'DISLIKE')"
          >
            <Icon name="thumbs-down" :size="15" />
          </button>
        </div>
      </div>
    </div>

    <!-- 流式检索/调工具进度提示 -->
    <div v-if="statusLabel" class="cs-status-pill">
      <span class="ss-dot ss-dot--live" />
      <span>{{ statusLabel }}</span>
    </div>
  </div>
</template>

<script setup lang="ts">
import Icon from '@/components/ui/Icon.vue'
import type { IconName } from '@/components/ui/icons'
import { resolveActionCardCta, resolveActionCardPath } from '@/features/cs/routeResolver'
import type {
  CsActionCard,
  CsEscalationReason,
  CsFeedbackRating,
  CsMessageFeedback,
  CsMessageRole,
  CsRetrieverResource,
  CsSourceType,
  CsTicketSuggestion,
} from '@/features/cs/types'
import { formatTime } from '@/utils/date'

export interface CsBubbleItem {
  id: string
  role: CsMessageRole | 'ADMIN'
  senderLabel?: string
  content: string
  createdAt?: string
  streaming?: boolean
  allowFeedback?: boolean
  retrieverResources?: CsRetrieverResource[]
  actionCards?: CsActionCard[]
  suggestTicket?: CsTicketSuggestion
  myFeedback?: CsMessageFeedback | null
}

interface TextSegment {
  key: string
  text: string
  bold: boolean
}

interface TextBlock {
  key: string
  isBullet: boolean
  segments: TextSegment[]
}

const props = withDefaults(
  defineProps<{
    items: CsBubbleItem[]
    selfRole?: 'USER' | 'ADMIN'
    readonly?: boolean
    statusLabel?: string
    lockedTicket?: { id: string; ticketNo: string } | null
  }>(),
  {
    selfRole: 'USER',
    readonly: false,
    statusLabel: '',
    lockedTicket: null,
  },
)

const emit = defineEmits<{
  'open-source': [resource: CsRetrieverResource]
  navigate: [path: string, card: CsActionCard]
  feedback: [messageId: string, rating: CsFeedbackRating]
  'request-ticket': [messageId: string]
  'view-ticket': [ticketId: string]
}>()

/**
 * 判断气泡是否靠右展示：
 * - 用户视角（USER）：自己发出的消息靠右，AI 与官方人工客服均靠左；
 * - 后台视角（ADMIN）：服务方（官方客服与 AI 助手）靠右，参会者消息靠左，保证历史对话同样清晰左右分列。
 */
function isRightAligned(item: CsBubbleItem): boolean {
  if (props.selfRole === 'ADMIN') {
    return item.role === 'ADMIN' || item.role === 'ASSISTANT'
  }
  return item.role === 'USER'
}

/** 按视角与发送者角色返回气泡配色类，区分参会者、AI 助手与官方人工客服。 */
function bubbleToneClass(item: CsBubbleItem): string {
  if (item.role === 'SYSTEM') return 'is-system'
  if (props.selfRole === 'ADMIN') {
    if (item.role === 'ADMIN') return 'is-self'
    if (item.role === 'ASSISTANT') return 'is-ai-right'
    return 'is-peer'
  }
  if (item.role === 'USER') return 'is-self'
  if (item.role === 'ADMIN') return 'is-staff-left'
  return 'is-peer'
}

/**
 * 将纯文本安全拆解为段落、无序列表和加粗片段，杜绝裸 v-html 引发 XSS。
 *
 * @param raw 原始消息文本
 * @returns 可供模板安全遍历的结构化文本块
 */
function parseSafeBlocks(raw: string): TextBlock[] {
  const lines = raw.split(/\r?\n/)
  return lines.map((line, lineIdx) => {
    const trimmed = line.trimStart()
    const isBullet = trimmed.startsWith('- ') || trimmed.startsWith('• ')
    const textBody = isBullet ? trimmed.slice(2) : line
    const parts = textBody.split(/(\*\*[^*]+\*\*)/g).filter((seg) => seg.length > 0)
    const segments: TextSegment[] = parts.map((part, segIdx) => {
      const isBold = part.startsWith('**') && part.endsWith('**') && part.length > 4
      return {
        key: `${lineIdx}-${segIdx}`,
        text: isBold ? part.slice(2, -2) : part,
        bold: isBold,
      }
    })
    return {
      key: `line-${lineIdx}`,
      isBullet,
      segments: segments.length ? segments : [{ key: `${lineIdx}-empty`, text: ' ', bold: false }],
    }
  })
}

function sourceIcon(type: CsSourceType): IconName {
  if (type === 'PDF') return 'file-text'
  if (type === 'MARKDOWN') return 'book-open'
  return 'message-circle'
}

function cardIcon(type: CsActionCard['type']): IconName {
  if (type === 'ACTIVITY') return 'calendar'
  if (type === 'PAYMENT_PRODUCT') return 'ticket'
  return 'shopping-cart'
}

function escalationLabel(reason: CsEscalationReason | null): string {
  if (reason === 'PAYMENT_DISPUTE') return '涉及支付/订单异常，建议转交人工专员核查'
  if (reason === 'CONSECUTIVE_REFUSAL') return '连续未检索到可靠答案，建议提交人工工单'
  return '可附带当前对话摘要，一键提交人工客服处理'
}
</script>

<style scoped>
.cs-msg-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.cs-msg-row {
  display: flex;
}

.cs-msg-row.is-right {
  justify-content: flex-end;
}

.cs-msg-col {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-width: 86%;
}

.cs-msg-row.is-right .cs-msg-col {
  align-items: flex-end;
}

.cs-msg-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--ss-subtle);
  padding: 0 4px;
}

.cs-msg-sender {
  font-weight: 500;
  color: var(--ss-muted);
}

.cs-bubble {
  padding: 10px 14px;
  border-radius: 16px;
  font-size: var(--ss-fs-sm);
  line-height: 1.65;
  word-break: break-word;
}

/* 对方气泡统一增加细边框，避免在浅灰或白色背景下隐身 */
.cs-bubble.is-peer {
  background: var(--ss-bg-soft);
  color: var(--ss-ink);
  border: 1px solid var(--ss-line);
  border-bottom-left-radius: 6px;
}

.cs-bubble.is-staff-left {
  background: var(--ss-teal-soft);
  color: var(--ss-ink);
  border: 1px solid color-mix(in srgb, var(--ss-teal) 26%, var(--ss-line));
  border-bottom-left-radius: 6px;
}

.cs-bubble.is-self {
  background: var(--ss-navy);
  color: var(--ss-bg);
  border-bottom-right-radius: 6px;
}

.cs-bubble.is-ai-right {
  background: var(--ss-teal-soft);
  color: var(--ss-ink);
  border: 1px solid color-mix(in srgb, var(--ss-teal) 26%, var(--ss-line));
  border-bottom-right-radius: 6px;
}

.cs-bubble.is-system {
  background: var(--ss-fill);
  color: var(--ss-muted);
  font-size: var(--ss-fs-xs);
}

.cs-block + .cs-block {
  margin-top: 4px;
}

.cs-block.is-bullet {
  display: flex;
  align-items: flex-start;
  gap: 6px;
}

.cs-bullet-dot {
  font-weight: 700;
  flex-shrink: 0;
}

.cs-cursor {
  display: inline-block;
  width: 6px;
  height: 14px;
  margin-left: 3px;
  vertical-align: -2px;
  background: var(--ss-teal);
  border-radius: 2px;
  animation: cs-blink 0.9s steps(2) infinite;
}

@keyframes cs-blink {
  50% {
    opacity: 0;
  }
}

.cs-sources {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.cs-sources-label {
  font-size: 12px;
  color: var(--ss-subtle);
}

.cs-source-chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  max-width: 100%;
  padding: 4px 10px;
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-pill);
  background: var(--ss-bg);
  color: var(--ss-ink-2);
  font-size: 12px;
  cursor: pointer;
  transition: border-color var(--ss-dur) var(--ss-ease), background-color var(--ss-dur) var(--ss-ease);
}

.cs-source-chip:hover {
  border-color: var(--ss-teal);
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
}

.cs-source-title {
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 170px;
}

.cs-source-loc {
  color: var(--ss-subtle);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  max-width: 140px;
}

.cs-actions {
  display: flex;
  flex-direction: column;
  gap: 8px;
  width: 100%;
}

.cs-action-card {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-md);
  background: var(--ss-bg);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--ss-dur) var(--ss-ease), background-color var(--ss-dur) var(--ss-ease);
}

.cs-action-card:hover {
  border-color: var(--ss-navy);
  background: var(--ss-bg-soft);
}

.cs-action-icon {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border-radius: var(--ss-r-sm);
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
  flex-shrink: 0;
}

.cs-action-body {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.cs-action-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ss-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cs-action-sub {
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-action-cta {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-size: 12px;
  font-weight: 500;
  color: var(--ss-navy);
  flex-shrink: 0;
}

.cs-escalate-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  width: 100%;
  padding: 10px 12px;
  border: 1px solid var(--ss-line-strong);
  border-radius: var(--ss-r-md);
  background: var(--ss-bg-soft);
}

.cs-escalate-text {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--ss-ink-2);
  line-height: 1.45;
}

.cs-escalate-text.is-submitted {
  color: var(--ss-success);
  font-weight: 600;
}

.cs-feedback-bar {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  margin-top: -2px;
}

.cs-thumb-btn {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border: 0;
  border-radius: var(--ss-r-sm);
  background: transparent;
  color: var(--ss-subtle);
  cursor: pointer;
  transition: background-color var(--ss-dur) var(--ss-ease), color var(--ss-dur) var(--ss-ease);
}

.cs-thumb-btn:hover {
  background: var(--ss-fill);
  color: var(--ss-ink);
}

.cs-thumb-btn.is-liked {
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
}

.cs-thumb-btn.is-disliked {
  background: color-mix(in srgb, var(--ss-danger) 12%, var(--ss-bg));
  color: var(--ss-danger);
}

.cs-status-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  align-self: flex-start;
  padding: 6px 12px;
  border-radius: var(--ss-r-pill);
  background: var(--ss-fill);
  color: var(--ss-muted);
  font-size: 12px;
}
</style>
