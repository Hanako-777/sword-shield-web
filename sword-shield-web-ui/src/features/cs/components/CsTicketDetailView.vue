<template>
  <div class="cs-ticket-detail">
    <!-- 顶部工单元信息头（前后台统一样式，操作按钮由父组件通过插槽传入） -->
    <header class="cs-td-head">
      <div class="cs-td-head-main">
        <div class="cs-td-badges">
          <span class="cs-td-no">{{ detail.ticket.ticketNo }}</span>
          <span class="cs-td-status" :class="`is-${detail.ticket.status.toLowerCase()}`">
            {{ statusText(detail.ticket.status) }}
          </span>
          <span class="cs-td-pill">{{ categoryText(detail.ticket.category) }}</span>
          <span v-if="showUser" class="cs-td-pill">参会者：{{ detail.ticket.username }}</span>
        </div>
        <h3 class="cs-td-title">{{ detail.ticket.title }}</h3>
        <div class="cs-td-time">提交于 {{ formatDateTime(detail.ticket.createdAt) }}</div>
      </div>
      <div v-if="$slots['header-actions']" class="cs-td-actions">
        <slot name="header-actions" />
      </div>
    </header>

    <!-- 顶部 AI 摘要卡片 -->
    <div class="cs-td-summary">
      <div class="cs-td-summary-head">
        <Icon name="bot" :size="15" />
        <span>AI 对话摘要（转人工自动生成）</span>
      </div>
      <p class="cs-td-summary-body">{{ detail.ticket.aiSummary }}</p>
    </div>

    <!-- 纯白消息流区：统一复用 CsMessageList，确保前后台气泡视觉 100% 一致 -->
    <div ref="scrollAreaRef" class="cs-td-messages">
      <template v-if="aiBubbleItems.length">
        <div class="cs-td-divider">
          <span>转人工前的 AI 对话记录（{{ aiBubbleItems.length }} 条）</span>
        </div>
        <CsMessageList :items="aiBubbleItems" :self-role="viewerRole" readonly />
      </template>

      <div class="cs-td-divider">
        <span>人工工单处理记录（{{ ticketBubbleItems.length }} 条）</span>
      </div>
      <CsMessageList :items="ticketBubbleItems" :self-role="viewerRole" readonly />
    </div>

    <!-- 底部回复 / 状态栏（由前台我的工单或后台工单台分别注入） -->
    <footer v-if="$slots.footer" class="cs-td-footer">
      <slot name="footer" />
    </footer>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import Icon from '@/components/ui/Icon.vue'
import CsMessageList, { type CsBubbleItem } from '@/features/cs/components/CsMessageList.vue'
import type { CsTicketCategory, CsTicketDetail, CsTicketStatus } from '@/features/cs/types'
import { formatDateTime } from '@/utils/date'

const props = withDefaults(
  defineProps<{
    detail: CsTicketDetail
    viewerRole: 'USER' | 'ADMIN'
    showUser?: boolean
  }>(),
  {
    showUser: false,
  },
)

const scrollAreaRef = ref<HTMLElement | null>(null)

/** 将转人工前 AI 对话转为共用气泡项。 */
const aiBubbleItems = computed<CsBubbleItem[]>(() =>
  props.detail.aiMessages.map((msg) => ({
    id: `ai-${msg.id}`,
    role: msg.role,
    senderLabel:
      msg.role === 'USER'
        ? props.viewerRole === 'USER'
          ? '我（AI 咨询）'
          : `${props.detail.ticket.username}（AI 咨询）`
        : '大会助手（AI）',
    content: msg.content,
    createdAt: msg.createdAt,
    allowFeedback: false,
  })),
)

/** 将人工工单来往留言转为共用气泡项。 */
const ticketBubbleItems = computed<CsBubbleItem[]>(() =>
  props.detail.ticketMessages.map((msg) => ({
    id: `tk-${msg.id}`,
    role: msg.senderRole === 'ADMIN' ? 'ADMIN' : 'USER',
    senderLabel:
      msg.senderRole === 'USER'
        ? props.viewerRole === 'USER'
          ? '我'
          : msg.senderName
        : `${msg.senderName}（人工专员）`,
    content: msg.content,
    createdAt: msg.createdAt,
    allowFeedback: false,
  })),
)

/** 滚动消息区到底部，便于查看最新回复。 */
async function scrollToBottom(): Promise<void> {
  await nextTick()
  if (scrollAreaRef.value) {
    scrollAreaRef.value.scrollTop = scrollAreaRef.value.scrollHeight
  }
}

watch(
  () => [props.detail.ticket.id, props.detail.ticketMessages.length],
  () => {
    void scrollToBottom()
  },
  { immediate: true },
)

function statusText(status: CsTicketStatus): string {
  switch (status) {
    case 'OPEN':
      return '待受理'
    case 'REPLIED':
      return '已答复'
    case 'CLOSED':
      return '已关闭'
  }
}

function categoryText(category: CsTicketCategory): string {
  switch (category) {
    case 'TICKET_PAYMENT':
      return '票务与支付'
    case 'REGISTRATION':
      return '活动报名'
    case 'SCHEDULE':
      return '大会日程'
    case 'OTHER':
      return '其他问题'
  }
}

defineExpose({
  scrollToBottom,
})
</script>

<style scoped>
.cs-ticket-detail {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: var(--ss-bg);
}

.cs-td-head {
  padding: 16px 20px;
  border-bottom: 1px solid var(--ss-line);
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  flex-wrap: wrap;
}

.cs-td-head-main {
  min-width: 0;
}

.cs-td-badges {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.cs-td-no {
  font-family: var(--ss-font-mono);
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-td-status {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: var(--ss-r-badge);
}

.cs-td-status.is-open {
  background: color-mix(in srgb, var(--ss-warning) 14%, var(--ss-bg));
  color: var(--ss-warning);
}

.cs-td-status.is-replied {
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
}

.cs-td-status.is-closed {
  background: var(--ss-fill);
  color: var(--ss-muted);
}

.cs-td-pill {
  font-size: 12px;
  color: var(--ss-ink-2);
  background: var(--ss-fill);
  padding: 2px 8px;
  border-radius: var(--ss-r-badge);
}

.cs-td-title {
  margin: 8px 0 4px;
  font-size: 16px;
  font-weight: 700;
  color: var(--ss-ink);
  line-height: 1.4;
}

.cs-td-time {
  font-size: 12px;
  color: var(--ss-subtle);
}

.cs-td-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}

.cs-td-summary {
  margin: 14px 20px 0;
  padding: 12px 14px;
  border-radius: var(--ss-r-md);
  background: var(--ss-teal-soft);
  border: 1px solid color-mix(in srgb, var(--ss-teal) 26%, var(--ss-line));
}

.cs-td-summary-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 700;
  color: var(--ss-teal-ink);
  margin-bottom: 5px;
}

.cs-td-summary-body {
  margin: 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--ss-ink-2);
}

/* 纯白底色保证浅灰/青色/深蓝三类气泡对比清晰；由父容器定高并内部滚动 */
.cs-td-messages {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  background: var(--ss-bg);
}

.cs-td-divider {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-td-divider::before,
.cs-td-divider::after {
  content: '';
  flex: 1;
  height: 1px;
  background: var(--ss-line);
}

.cs-td-footer {
  border-top: 1px solid var(--ss-line);
  background: var(--ss-bg);
}
</style>
