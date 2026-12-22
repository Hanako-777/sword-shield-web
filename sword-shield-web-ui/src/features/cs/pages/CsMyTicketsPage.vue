<template>
  <section class="cs-my-tickets-page">
    <header class="cs-page-head">
      <div>
        <h2 class="cs-page-title">我的工单</h2>
        <p class="cs-page-sub">
          查看由「大会助手」转交的人工服务进度与官方答复；如需发起新工单，请在右下角大会助手对话中转人工。
        </p>
      </div>
      <el-button :loading="listLoading" @click="loadTickets">
        <Icon name="refresh-cw" :size="14" />
        <span class="cs-btn-gap">刷新</span>
      </el-button>
    </header>

    <div class="cs-ticket-split">
      <!-- 左侧工单列表（无“新建工单”入口，仅展示由 AI 会话转交的工单） -->
      <aside v-loading="listLoading" class="cs-ticket-list-pane">
        <div v-if="!listLoading && tickets.length === 0" class="cs-empty-pane">
          <Icon name="ticket" :size="28" />
          <p>暂无人工工单记录</p>
          <span>在右下角「大会助手」遇到无法解决或需人工核查的问题时，可一键附带对话摘要提交工单。</span>
        </div>

        <button
          v-for="item in tickets"
          :key="item.id"
          type="button"
          class="cs-ticket-row"
          :class="{ 'is-active': selectedTicketId === item.id }"
          @click="openDetail(item.id)"
        >
          <div class="cs-ticket-row-top">
            <span class="cs-ticket-no">{{ item.ticketNo }}</span>
            <div class="cs-ticket-badges">
              <span v-if="item.userUnread" class="cs-unread-dot" aria-label="有新回复" />
              <span class="cs-status-tag" :class="`is-${item.status.toLowerCase()}`">
                {{ statusText(item.status) }}
              </span>
            </div>
          </div>
          <div class="cs-ticket-row-title">{{ item.title }}</div>
          <div class="cs-ticket-row-meta">
            <span>{{ categoryText(item.category) }}</span>
            <span>{{ formatDateTime(item.updatedAt) }}</span>
          </div>
        </button>
      </aside>

      <!-- 右侧工单详情（与管理后台复用同一个 CsTicketDetailView） -->
      <main v-loading="detailLoading" class="cs-ticket-detail-pane">
        <div v-if="!activeDetail && !detailLoading" class="cs-empty-pane">
          <Icon name="message-circle" :size="28" />
          <p>选择左侧工单查看处理进度、AI 摘要与官方回复</p>
        </div>

        <CsTicketDetailView v-else-if="activeDetail" :detail="activeDetail" viewer-role="USER">
          <template #header-actions>
            <el-button
              v-if="activeDetail.ticket.status !== 'CLOSED'"
              size="small"
              :loading="closing"
              @click="handleCloseTicket"
            >
              已解决，关闭工单
            </el-button>
          </template>

          <template #footer>
            <div v-if="activeDetail.ticket.status !== 'CLOSED'" class="cs-user-composer">
              <div class="cs-composer-box">
                <textarea
                  v-model="replyInput"
                  rows="2"
                  maxlength="1000"
                  class="cs-composer-textarea"
                  placeholder="还没解决？输入补充说明或追问（发送后工单将重新进入「待受理」状态）..."
                  @keydown.enter.exact.prevent="handleAppendMessage"
                />
                <div class="cs-composer-foot">
                  <span class="cs-composer-hint">Enter 发送 · Shift+Enter 换行</span>
                  <el-button
                    type="primary"
                    size="small"
                    :loading="sending"
                    :disabled="!replyInput.trim()"
                    @click="handleAppendMessage"
                  >
                    <Icon name="send" :size="13" />
                    <span class="cs-btn-gap">发送追问</span>
                  </el-button>
                </div>
              </div>
            </div>
            <div v-else class="cs-closed-banner">
              <Icon name="check-circle" :size="15" />
              <span>该工单已于 {{ formatDateTime(activeDetail.ticket.closedAt) }} 关闭；如有新问题请点击右下角「大会助手」开启新对话。</span>
            </div>
          </template>
        </CsTicketDetailView>
      </main>
    </div>
  </section>
</template>

<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'
import {
  appendMyCsTicketMessage,
  closeMyCsTicket,
  formatCsError,
  getMyCsTicketDetail,
  listMyCsTickets,
} from '@/features/cs/api'
import CsTicketDetailView from '@/features/cs/components/CsTicketDetailView.vue'
import type {
  CsRequestAuth,
  CsTicketCategory,
  CsTicketDetail,
  CsTicketStatus,
  CsTicketSummary,
} from '@/features/cs/types'
import { formatDateTime } from '@/utils/date'

const props = withDefaults(
  defineProps<{
    requestAuth?: CsRequestAuth
    initialTicketId?: string | null
  }>(),
  {
    requestAuth: undefined,
    initialTicketId: null,
  },
)

const emit = defineEmits<{
  'unread-change': [count: number]
}>()

const listLoading = ref(false)
const detailLoading = ref(false)
const sending = ref(false)
const closing = ref(false)

const tickets = ref<CsTicketSummary[]>([])
const selectedTicketId = ref<string | null>(null)
const activeDetail = ref<CsTicketDetail | null>(null)
const replyInput = ref('')

/** 加载本人全部工单并同步未读红点数。 */
async function loadTickets(preferredTicketId?: string | null): Promise<void> {
  listLoading.value = true
  try {
    // 1. 拉取个人工单列表并向上同步未读红点数。
    const res = await listMyCsTickets(props.requestAuth)
    tickets.value = res.items
    emit('unread-change', res.unreadCount)

    // 2. 优先打开指定工单；否则保留当前选中项或自动打开首条工单。
    const targetId =
      preferredTicketId && tickets.value.some((t) => t.id === preferredTicketId)
        ? preferredTicketId
        : selectedTicketId.value && tickets.value.some((t) => t.id === selectedTicketId.value)
          ? selectedTicketId.value
          : (tickets.value[0]?.id ?? null)

    if (targetId) {
      await openDetail(targetId)
    } else {
      selectedTicketId.value = null
      activeDetail.value = null
    }
  } catch (error) {
    ElMessage.error(formatCsError(error, '加载我的工单失败'))
  } finally {
    listLoading.value = false
  }
}

/** 打开工单详情（服务端同时消除该工单未读红点）。 */
async function openDetail(ticketId: string): Promise<void> {
  selectedTicketId.value = ticketId
  detailLoading.value = true
  try {
    const detail = await getMyCsTicketDetail(ticketId, props.requestAuth)
    activeDetail.value = detail

    // 同步消除列表项上的未读红点，并更新头部未读统计。
    const target = tickets.value.find((item) => item.id === ticketId)
    if (target && target.userUnread) {
      target.userUnread = false
      emit('unread-change', tickets.value.filter((item) => item.userUnread).length)
    }
  } catch (error) {
    ElMessage.error(formatCsError(error, '加载工单详情失败'))
  } finally {
    detailLoading.value = false
  }
}

/** 提交追问并将工单重新切回待受理（OPEN）。 */
async function handleAppendMessage(): Promise<void> {
  const content = replyInput.value.trim()
  if (!content || !activeDetail.value || sending.value) return

  sending.value = true
  try {
    const created = await appendMyCsTicketMessage(activeDetail.value.ticket.id, content, props.requestAuth)
    activeDetail.value.ticketMessages.push(created)
    activeDetail.value.ticket.status = 'OPEN'
    activeDetail.value.ticket.updatedAt = created.createdAt
    replyInput.value = ''

    const listItem = tickets.value.find((item) => item.id === activeDetail.value?.ticket.id)
    if (listItem) {
      listItem.status = 'OPEN'
      listItem.updatedAt = created.createdAt
    }
    ElMessage.success('追问已发送，工单已重新进入待受理状态')
  } catch (error) {
    ElMessage.error(formatCsError(error, '发送追问失败'))
  } finally {
    sending.value = false
  }
}

/** 参会者确认已解决并关闭工单。 */
async function handleCloseTicket(): Promise<void> {
  if (!activeDetail.value || closing.value) return
  try {
    await ElMessageBox.confirm('确认问题已解决并关闭该工单？关闭后将不再接收追问。', '确认关闭工单', {
      type: 'info',
      confirmButtonText: '确认关闭',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }

  closing.value = true
  try {
    const updated = await closeMyCsTicket(activeDetail.value.ticket.id, props.requestAuth)
    activeDetail.value.ticket = updated
    const listItem = tickets.value.find((item) => item.id === updated.id)
    if (listItem) {
      listItem.status = updated.status
      listItem.updatedAt = updated.updatedAt
      listItem.closedAt = updated.closedAt
    }
    ElMessage.success('工单已关闭，感谢您的反馈')
  } catch (error) {
    ElMessage.error(formatCsError(error, '关闭工单失败'))
  } finally {
    closing.value = false
  }
}

watch(
  () => props.initialTicketId,
  (nextId) => {
    if (nextId) {
      void loadTickets(nextId)
    }
  },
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

onMounted(() => {
  void loadTickets(props.initialTicketId)
})

defineExpose({
  refresh: loadTickets,
})
</script>

<style scoped>
.cs-my-tickets-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.cs-page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  gap: 16px;
  flex-wrap: wrap;
}

.cs-page-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  color: var(--ss-ink);
}

.cs-page-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--ss-muted);
}

.cs-btn-gap {
  margin-left: 5px;
}

.cs-ticket-split {
  display: grid;
  grid-template-columns: 320px minmax(0, 1fr);
  gap: 16px;
  height: clamp(600px, calc(100vh - 210px), 760px);
  align-items: stretch;
}

.cs-ticket-list-pane,
.cs-ticket-detail-pane {
  height: 100%;
  min-height: 0;
  background: var(--ss-bg);
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-lg);
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.cs-ticket-list-pane {
  overflow-y: auto;
}

.cs-ticket-row {
  width: 100%;
  text-align: left;
  border: none;
  border-bottom: 1px solid var(--ss-line);
  background: var(--ss-bg);
  padding: 13px 14px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 6px;
  transition: background var(--ss-dur) var(--ss-ease);
}

.cs-ticket-row:hover {
  background: var(--ss-row-hover);
}

.cs-ticket-row.is-active {
  background: var(--ss-teal-soft);
  box-shadow: inset 3px 0 0 var(--ss-navy);
}

.cs-ticket-row-top {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}

.cs-ticket-no {
  font-family: var(--ss-font-mono);
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-ticket-badges {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.cs-unread-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--ss-danger);
}

.cs-status-tag {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: var(--ss-r-badge);
}

.cs-status-tag.is-open {
  background: color-mix(in srgb, var(--ss-warning) 14%, var(--ss-bg));
  color: var(--ss-warning);
}

.cs-status-tag.is-replied {
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
}

.cs-status-tag.is-closed {
  background: var(--ss-fill);
  color: var(--ss-muted);
}

.cs-ticket-row-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--ss-ink);
  line-height: 1.4;
}

.cs-ticket-row-meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: var(--ss-subtle);
}

.cs-user-composer {
  padding: 14px 20px;
}

.cs-composer-box {
  border: 1px solid var(--ss-line-strong);
  border-radius: var(--ss-r-md);
  background: var(--ss-bg);
  padding: 10px 12px 8px;
  transition: border-color var(--ss-dur) var(--ss-ease);
}

.cs-composer-box:focus-within {
  border-color: var(--ss-navy);
}

.cs-composer-textarea {
  width: 100%;
  border: none;
  outline: none;
  resize: none;
  background: transparent;
  color: var(--ss-ink);
  font-family: inherit;
  font-size: var(--ss-fs-sm);
  line-height: 1.55;
}

.cs-composer-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 6px;
}

.cs-composer-hint {
  font-size: 12px;
  color: var(--ss-subtle);
}

.cs-closed-banner {
  padding: 14px 20px;
  background: var(--ss-fill);
  color: var(--ss-muted);
  font-size: 13px;
  display: flex;
  align-items: center;
  gap: 8px;
}

.cs-empty-pane {
  flex: 1;
  min-height: 260px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 28px;
  text-align: center;
  color: var(--ss-muted);
  font-size: 13px;
}

.cs-empty-pane p {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--ss-ink);
}

@media (max-width: 920px) {
  .cs-ticket-split {
    grid-template-columns: 1fr;
    height: auto;
  }

  .cs-ticket-list-pane {
    max-height: 280px;
  }

  .cs-ticket-detail-pane {
    height: 620px;
  }
}
</style>
