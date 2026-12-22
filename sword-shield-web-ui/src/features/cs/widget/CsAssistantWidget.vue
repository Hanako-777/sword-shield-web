<template>
  <div class="cs-widget-root">
    <!-- 智能对话浮窗（位置根据可拖动悬浮球自动计算，始终保持在可视区内） -->
    <transition name="cs-pop">
      <section v-if="open" class="cs-panel" :style="panelStyle" aria-label="大会助手">
        <!-- 极简一行顶栏：左仅留「大会助手」，右放历史会话 / 新对话 / 关闭图标 -->
        <header class="cs-head">
          <div class="cs-head-brand">
            <span class="cs-head-avatar">
              <Icon name="bot" :size="17" />
            </span>
            <span class="cs-title">大会助手</span>
          </div>

          <div class="cs-head-actions">
            <el-popover
              v-if="effectiveLoggedIn"
              v-model:visible="historyVisible"
              placement="bottom-end"
              :width="288"
              trigger="click"
              popper-class="cs-history-popover"
            >
              <template #reference>
                <button type="button" class="cs-icon-btn" title="历史会话" aria-label="历史会话">
                  <Icon name="history" :size="16" />
                </button>
              </template>

              <div class="cs-history-menu">
                <div class="cs-history-title">历史会话</div>
                <div v-if="sessions.length === 0" class="cs-history-empty">暂无历史对话记录</div>
                <button
                  v-for="s in sessions"
                  :key="s.id"
                  type="button"
                  class="cs-history-item"
                  :class="{ 'is-active': currentSessionId === s.id }"
                  @click="selectHistorySession(s.id)"
                >
                  <div class="cs-history-item-top">
                    <span class="cs-history-item-title">{{ s.title }}</span>
                    <span v-if="s.status === 'ESCALATED'" class="cs-history-tag">已转工单</span>
                  </div>
                  <span class="cs-history-time">{{ formatDateTime(s.updatedAt) }}</span>
                </button>
              </div>
            </el-popover>

            <button
              v-if="effectiveLoggedIn"
              type="button"
              class="cs-icon-btn"
              title="新对话"
              aria-label="开启新对话"
              @click="startNewSession"
            >
              <Icon name="square-pen" :size="16" />
            </button>

            <button
              type="button"
              class="cs-icon-btn"
              title="收起"
              aria-label="关闭窗口"
              @click="open = false"
            >
              <Icon name="x" :size="17" />
            </button>
          </div>
        </header>

        <!-- 未登录门禁 -->
        <div v-if="!effectiveLoggedIn" class="cs-login-gate">
          <div class="gate-icon">
            <Icon name="lock" :size="24" />
          </div>
          <h3>登录后开启大会助手</h3>
          <p>登录后可咨询大会资料、查询本人报名与购票订单，并在需要时转交人工工单处理。</p>
          <el-button type="primary" @click="emit('login-required')">前往登录</el-button>
        </div>

        <!-- 已登录对话主体 -->
        <template v-else>
          <div ref="msgScrollRef" v-loading="loadingMessages" class="cs-msg-area">
            <CsMessageList
              :items="bubbleItems"
              self-role="USER"
              :status-label="streamStatusLabel"
              :locked-ticket="lockedTicketInfo"
              @open-source="handleOpenSource"
              @navigate="(path, card) => emit('navigate', path, card)"
              @feedback="handleFeedback"
              @request-ticket="openTicketDialog"
              @view-ticket="(ticketId) => emit('open-ticket', ticketId)"
            />

            <!-- 仅新对话显示：3 条竖排快捷提问，开始对话后自动消失 -->
            <div v-if="showStarterPrompts" class="cs-starter-list">
              <button
                v-for="prompt in starterPrompts"
                :key="prompt"
                type="button"
                class="cs-starter-item"
                :disabled="streaming"
                @click="handleSend(prompt)"
              >
                <span>{{ prompt }}</span>
                <Icon name="arrow-right" :size="14" class="cs-starter-arrow" />
              </button>
            </div>
          </div>

          <!-- 已转人工工单的会话锁定为只读，避免重复提单与人机串台 -->
          <div v-if="isSessionLocked" class="cs-locked-bar">
            <div class="cs-locked-text">
              <Icon name="check-circle" :size="15" />
              <span>
                本对话已转人工工单（{{ activeSession?.ticketNo }}），后续请在「我的工单」继续沟通。
              </span>
            </div>
            <div class="cs-locked-actions">
              <el-button
                v-if="activeSession?.ticketId"
                size="small"
                type="primary"
                plain
                @click="emit('open-ticket', activeSession.ticketId)"
              >
                查看工单进度
              </el-button>
              <el-button size="small" type="primary" @click="startNewSession">开启新对话</el-button>
            </div>
          </div>

          <!-- 主流 AI 产品一体化圆角大输入框（多行自动增高，无原生滚动条干扰） -->
          <div v-else class="cs-composer-wrap">
            <div class="cs-composer-box">
              <textarea
                ref="textareaRef"
                v-model="inputText"
                rows="2"
                maxlength="2000"
                class="cs-composer-input"
                placeholder="问白皮书、退票规则、实时活动或我的订单..."
                @input="autoResizeTextarea"
                @keydown.enter.exact.prevent="handleSend()"
              />
              <div class="cs-composer-toolbar">
                <span class="cs-composer-hint">Enter 发送 · Shift+Enter 换行</span>
                <button
                  v-if="streaming"
                  type="button"
                  class="cs-send-btn is-stop"
                  title="停止生成"
                  aria-label="停止生成"
                  @click="stopStreaming"
                >
                  <span class="cs-stop-square" />
                </button>
                <button
                  v-else
                  type="button"
                  class="cs-send-btn"
                  :disabled="!inputText.trim()"
                  title="发送"
                  aria-label="发送消息"
                  @click="handleSend()"
                >
                  <Icon name="send" :size="15" />
                </button>
              </div>
            </div>
          </div>
        </template>
      </section>
    </transition>

    <!-- 可拖动圆形机器人悬浮球（当窗口极窄导致会遮挡浮窗时自动暂隐，避免压住面板） -->
    <button
      v-show="!hideFabWhileOpen"
      type="button"
      class="cs-fab"
      :class="{ 'is-open': open, 'is-dragging': dragging }"
      :style="fabStyle"
      :title="open ? '收起大会助手' : '大会助手（可拖动位置）'"
      :aria-label="open ? '收起大会助手' : '打开大会助手'"
      @pointerdown="onFabPointerDown"
      @click="onFabClick"
    >
      <Icon :name="open ? 'x' : 'bot'" :size="24" />
    </button>

    <CsSourceDrawer v-model:visible="sourceDrawerVisible" :resource="activeSource" :request-auth="requestAuth" />
    <CsTicketDraftDialog
      v-model:visible="ticketDialogVisible"
      :session-id="currentSessionId || null"
      :request-auth="requestAuth"
      @created="handleTicketCreated"
    />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { isUserLoggedIn } from '@/api'
import Icon from '@/components/ui/Icon.vue'
import {
  formatCsError,
  listCsSessionMessages,
  listCsSessions,
  streamCsChat,
  submitCsFeedback,
} from '@/features/cs/api'
import CsMessageList, { type CsBubbleItem } from '@/features/cs/components/CsMessageList.vue'
import CsSourceDrawer from '@/features/cs/components/CsSourceDrawer.vue'
import CsTicketDraftDialog from '@/features/cs/components/CsTicketDraftDialog.vue'
import type {
  CsActionCard,
  CsFeedbackRating,
  CsMessage,
  CsRequestAuth,
  CsRetrieverResource,
  CsSessionSummary,
  CsTicketSummary,
} from '@/features/cs/types'
import { formatDateTime } from '@/utils/date'

const FAB_SIZE = 52
const EDGE_MARGIN = 20
const PANEL_WIDTH = 408
const PANEL_HEIGHT = 600

const props = withDefaults(
  defineProps<{
    loggedIn?: boolean
    requestAuth?: CsRequestAuth
    defaultOpen?: boolean
  }>(),
  {
    loggedIn: undefined,
    requestAuth: undefined,
    defaultOpen: false,
  },
)

const emit = defineEmits<{
  navigate: [path: string, card: CsActionCard]
  'login-required': []
  'open-ticket': [ticketId: string]
  'ticket-created': [ticket: CsTicketSummary]
}>()

const starterPrompts = [
  'VIP 票能退吗？发票怎么开？',
  '白皮书里关于数据入表有什么建议？',
  '明天还有哪些活动？',
]

const open = ref(props.defaultOpen)
const historyVisible = ref(false)
const sessions = ref<CsSessionSummary[]>([])
const currentSessionId = ref<string>('')
const messages = ref<CsMessage[]>([])
const loadingMessages = ref(false)
const inputText = ref('')
const streaming = ref(false)
const streamingMsgId = ref<string | null>(null)
const streamStatusLabel = ref('')

const sourceDrawerVisible = ref(false)
const activeSource = ref<CsRetrieverResource | null>(null)
const ticketDialogVisible = ref(false)
const msgScrollRef = ref<HTMLElement | null>(null)
const textareaRef = ref<HTMLTextAreaElement | null>(null)

// 悬浮球位置与拖拽状态
const viewport = reactive({ width: 1280, height: 800 })
const fabPos = reactive({ x: 1200, y: 720 })
const dragging = ref(false)
let dragStartX = 0
let dragStartY = 0
let dragOriginX = 0
let dragOriginY = 0
let suppressNextClick = false

let abortController: AbortController | null = null

const effectiveLoggedIn = computed<boolean>(() =>
  props.loggedIn !== undefined ? props.loggedIn : isUserLoggedIn(),
)

const activeSession = computed<CsSessionSummary | null>(
  () => sessions.value.find((s) => s.id === currentSessionId.value) ?? null,
)

const isSessionLocked = computed<boolean>(() => activeSession.value?.status === 'ESCALATED')

const lockedTicketInfo = computed<{ id: string; ticketNo: string } | null>(() => {
  const s = activeSession.value
  if (s?.status === 'ESCALATED' && s.ticketId && s.ticketNo) {
    return { id: s.ticketId, ticketNo: s.ticketNo }
  }
  return null
})

/** 仅全新对话（还没有用户发出过问题）时展示 3 条竖排快捷提问。 */
const showStarterPrompts = computed<boolean>(
  () => !loadingMessages.value && !isSessionLocked.value && !messages.value.some((m) => m.role === 'USER'),
)

const bubbleItems = computed<CsBubbleItem[]>(() =>
  messages.value.map((m) => ({
    id: m.id,
    role: m.role,
    content: m.content,
    createdAt: m.createdAt,
    streaming: streamingMsgId.value === m.id,
    allowFeedback: m.id !== 'msg-init-welcome' && m.id !== 'msg-local-welcome',
    retrieverResources: m.retrieverResources,
    actionCards: m.actionCards,
    suggestTicket: m.suggestTicket,
    myFeedback: m.myFeedback,
  })),
)

const fabStyle = computed(() => ({
  left: `${fabPos.x}px`,
  top: `${fabPos.y}px`,
}))

/** 根据悬浮球当前坐标智能计算浮窗位置：优先上下展开，纵向空间不足时改为左右侧展开，彻底避开悬浮球遮挡。 */
const panelRect = computed(() => {
  const gap = 12
  const w = Math.min(PANEL_WIDTH, viewport.width - EDGE_MARGIN * 2)
  const h = Math.min(PANEL_HEIGHT, viewport.height - EDGE_MARGIN * 2)
  const isRightHalf = fabPos.x + FAB_SIZE / 2 > viewport.width / 2

  const canOpenAbove = fabPos.y - gap - h >= EDGE_MARGIN
  const canOpenBelow = fabPos.y + FAB_SIZE + gap + h <= viewport.height - EDGE_MARGIN

  let left: number
  let top: number

  if (canOpenAbove || canOpenBelow) {
    // 1. 纵向空间充足：浮窗在悬浮球正上方或正下方展开。
    const rawLeft = isRightHalf ? fabPos.x + FAB_SIZE - w : fabPos.x
    left = clamp(rawLeft, EDGE_MARGIN, Math.max(EDGE_MARGIN, viewport.width - w - EDGE_MARGIN))
    top = canOpenAbove ? fabPos.y - gap - h : fabPos.y + FAB_SIZE + gap
  } else {
    // 2. 悬浮球位于屏幕中段：改为向悬浮球左侧或右侧展开，留出间距不压住浮窗。
    const canOpenLeft = fabPos.x - gap - w >= EDGE_MARGIN
    const canOpenRight = fabPos.x + FAB_SIZE + gap + w <= viewport.width - EDGE_MARGIN

    if (isRightHalf && canOpenLeft) {
      left = fabPos.x - gap - w
    } else if (!isRightHalf && canOpenRight) {
      left = fabPos.x + FAB_SIZE + gap
    } else if (canOpenLeft) {
      left = fabPos.x - gap - w
    } else if (canOpenRight) {
      left = fabPos.x + FAB_SIZE + gap
    } else {
      left = clamp(
        isRightHalf ? fabPos.x + FAB_SIZE - w : fabPos.x,
        EDGE_MARGIN,
        Math.max(EDGE_MARGIN, viewport.width - w - EDGE_MARGIN),
      )
    }
    const idealTop = fabPos.y + FAB_SIZE / 2 - h / 2
    top = clamp(idealTop, EDGE_MARGIN, Math.max(EDGE_MARGIN, viewport.height - h - EDGE_MARGIN))
  }

  return { left, top, width: w, height: h }
})

const panelStyle = computed(() => ({
  left: `${panelRect.value.left}px`,
  top: `${panelRect.value.top}px`,
  width: `${panelRect.value.width}px`,
  height: `${panelRect.value.height}px`,
}))

/** 极窄视口下若浮窗与悬浮球发生矩形相交，则展开期间隐藏悬浮球（用户可通过顶栏关闭按钮收起）。 */
const hideFabWhileOpen = computed<boolean>(() => {
  if (!open.value) return false
  const p = panelRect.value
  const overlapX = fabPos.x < p.left + p.width + 4 && fabPos.x + FAB_SIZE > p.left - 4
  const overlapY = fabPos.y < p.top + p.height + 4 && fabPos.y + FAB_SIZE > p.top - 4
  return overlapX && overlapY
})

function clamp(val: number, min: number, max: number): number {
  return Math.min(Math.max(val, min), max)
}

function syncViewport(resetFab = false): void {
  viewport.width = window.innerWidth
  viewport.height = window.innerHeight
  if (resetFab) {
    fabPos.x = Math.max(EDGE_MARGIN, viewport.width - FAB_SIZE - 24)
    fabPos.y = Math.max(EDGE_MARGIN, viewport.height - FAB_SIZE - 24)
  } else {
    fabPos.x = clamp(fabPos.x, EDGE_MARGIN, Math.max(EDGE_MARGIN, viewport.width - FAB_SIZE - EDGE_MARGIN))
    fabPos.y = clamp(fabPos.y, EDGE_MARGIN, Math.max(EDGE_MARGIN, viewport.height - FAB_SIZE - EDGE_MARGIN))
  }
}

/** 按住机器人悬浮球开始拖动，位移超过 5px 判定为拖拽并抑制随后 click。 */
function onFabPointerDown(event: PointerEvent): void {
  if (event.button !== 0) return
  dragStartX = event.clientX
  dragStartY = event.clientY
  dragOriginX = fabPos.x
  dragOriginY = fabPos.y
  dragging.value = false
  suppressNextClick = false

  window.addEventListener('pointermove', onWindowPointerMove)
  window.addEventListener('pointerup', onWindowPointerUp)
}

function onWindowPointerMove(event: PointerEvent): void {
  const dx = event.clientX - dragStartX
  const dy = event.clientY - dragStartY
  if (!dragging.value && Math.hypot(dx, dy) > 5) {
    dragging.value = true
    suppressNextClick = true
  }
  if (!dragging.value) return
  fabPos.x = clamp(dragOriginX + dx, EDGE_MARGIN, Math.max(EDGE_MARGIN, viewport.width - FAB_SIZE - EDGE_MARGIN))
  fabPos.y = clamp(dragOriginY + dy, EDGE_MARGIN, Math.max(EDGE_MARGIN, viewport.height - FAB_SIZE - EDGE_MARGIN))
}

function onWindowPointerUp(): void {
  dragging.value = false
  window.removeEventListener('pointermove', onWindowPointerMove)
  window.removeEventListener('pointerup', onWindowPointerUp)
}

function onFabClick(): void {
  if (suppressNextClick) {
    suppressNextClick = false
    return
  }
  open.value = !open.value
  if (open.value && effectiveLoggedIn.value && !messages.value.length) {
    void initializeData()
  }
}

/** 输入框内容变化时平滑自适应高度，常规 2-5 行内不出现滚动条。 */
function autoResizeTextarea(): void {
  const el = textareaRef.value
  if (!el) return
  el.style.height = 'auto'
  const nextHeight = Math.min(Math.max(el.scrollHeight, 52), 132)
  el.style.height = `${nextHeight}px`
  el.style.overflowY = el.scrollHeight > 132 ? 'auto' : 'hidden'
}

function scrollToBottom(): void {
  if (msgScrollRef.value) {
    msgScrollRef.value.scrollTop = msgScrollRef.value.scrollHeight
  }
}

/** 初始化会话列表，默认停留在干净的新对话欢迎界面（历史会话收在顶部时钟图标内）。 */
async function initializeData(): Promise<void> {
  if (!effectiveLoggedIn.value) return
  loadingMessages.value = true
  try {
    sessions.value = await listCsSessions(props.requestAuth)
    startNewSession()
    await nextTick()
    scrollToBottom()
  } catch (error: unknown) {
    ElMessage.error(formatCsError(error, '初始化大会助手失败'))
  } finally {
    loadingMessages.value = false
  }
}

function startNewSession(): void {
  stopStreaming()
  historyVisible.value = false
  currentSessionId.value = ''
  messages.value = [
    {
      id: 'msg-local-welcome',
      sessionId: '',
      role: 'ASSISTANT',
      content: '您好！我是西湖论剑大会助手，可以为您解答票务退改、大会白皮书、实时活动余票及个人订单问题。',
      createdAt: new Date().toISOString(),
    },
  ]
  void nextTick(() => {
    autoResizeTextarea()
    scrollToBottom()
  })
}

async function selectHistorySession(sid: string): Promise<void> {
  historyVisible.value = false
  if (!sid || sid === currentSessionId.value) return
  stopStreaming()
  currentSessionId.value = sid
  loadingMessages.value = true
  try {
    messages.value = await listCsSessionMessages(sid, props.requestAuth)
    await nextTick()
    scrollToBottom()
  } catch (error: unknown) {
    ElMessage.error(formatCsError(error, '加载历史会话失败'))
  } finally {
    loadingMessages.value = false
  }
}

function stopStreaming(): void {
  if (abortController) {
    abortController.abort()
    abortController = null
  }
  streaming.value = false
  streamingMsgId.value = null
  streamStatusLabel.value = ''
}

async function handleSend(presetText?: string): Promise<void> {
  const text = (presetText ?? inputText.value).trim()
  if (!text || streaming.value || isSessionLocked.value) return
  if (!effectiveLoggedIn.value) {
    emit('login-required')
    return
  }

  // 1. 乐观写入用户消息与助手占位气泡。
  const tempUserId = `local-u-${Date.now()}`
  const tempAssistantId = `local-a-${Date.now()}`
  const now = new Date().toISOString()

  messages.value.push({
    id: tempUserId,
    sessionId: currentSessionId.value,
    role: 'USER',
    content: text,
    createdAt: now,
  })
  const assistantMsg: CsMessage = {
    id: tempAssistantId,
    sessionId: currentSessionId.value,
    role: 'ASSISTANT',
    content: '',
    createdAt: now,
  }
  messages.value.push(assistantMsg)

  inputText.value = ''
  await nextTick()
  autoResizeTextarea()
  scrollToBottom()

  // 2. 开启真实 SSE 流式请求并实时更新气泡。
  streaming.value = true
  streamingMsgId.value = tempAssistantId
  streamStatusLabel.value = '正在连接大会助手...'
  abortController = new AbortController()

  try {
    await streamCsChat(
      { sessionId: currentSessionId.value || null, message: text },
      {
        onMeta: (meta) => {
          currentSessionId.value = meta.sessionId
          assistantMsg.id = meta.assistantMessageId
          assistantMsg.sessionId = meta.sessionId
          assistantMsg.traceId = meta.traceId
          streamingMsgId.value = meta.assistantMessageId
          if (!sessions.value.some((s) => s.id === meta.sessionId)) {
            sessions.value.unshift({
              id: meta.sessionId,
              title: text.slice(0, 24),
              status: 'ACTIVE',
              ticketId: null,
              ticketNo: null,
              consecutiveRefusals: 0,
              updatedAt: new Date().toISOString(),
            })
          }
        },
        onStatus: (ev) => {
          streamStatusLabel.value = ev.label
        },
        onDelta: (ev) => {
          streamStatusLabel.value = ''
          assistantMsg.content += ev.text
          void nextTick(scrollToBottom)
        },
        onEnd: (ev) => {
          assistantMsg.intent = ev.intent
          assistantMsg.isRefusal = ev.isRefusal
          assistantMsg.retrieverResources = ev.retrieverResources
          assistantMsg.actionCards = ev.actionCards
          assistantMsg.suggestTicket = ev.suggestTicket
          streamStatusLabel.value = ''
          void nextTick(scrollToBottom)
        },
        onError: (ev) => {
          ElMessage.error(ev.traceId ? `${ev.message}（追踪号：${ev.traceId}）` : ev.message)
        },
      },
      abortController.signal,
      props.requestAuth,
    )
  } catch (error: unknown) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      if (!assistantMsg.content.trim()) {
        assistantMsg.content = '（已停止生成）'
      }
    } else {
      ElMessage.error(formatCsError(error, '发送消息失败'))
      if (!assistantMsg.content.trim()) {
        assistantMsg.content = '请求发送失败，请稍后重试。'
      }
    }
  } finally {
    streaming.value = false
    streamingMsgId.value = null
    streamStatusLabel.value = ''
    abortController = null
    await nextTick()
    scrollToBottom()
  }
}

async function handleFeedback(messageId: string, rating: CsFeedbackRating): Promise<void> {
  const target = messages.value.find((m) => m.id === messageId)
  if (!target) return
  try {
    const res = await submitCsFeedback(messageId, { rating }, props.requestAuth)
    target.myFeedback = res.feedback
    if (res.suggestTicket && !isSessionLocked.value) {
      target.suggestTicket = { suggested: true, reason: 'USER_REQUEST' }
      ElMessage.info('已记录您的反馈，可直接点击下方按钮提交人工工单')
    } else if (rating === 'LIKE') {
      ElMessage.success('感谢您的认可')
    }
  } catch (error: unknown) {
    ElMessage.error(formatCsError(error, '提交评价失败'))
  }
}

function handleOpenSource(resource: CsRetrieverResource): void {
  activeSource.value = resource
  sourceDrawerVisible.value = true
}

function openTicketDialog(): void {
  if (isSessionLocked.value) return
  ticketDialogVisible.value = true
}

/** 提交工单成功后立即锁定当前 AI 会话为 ESCALATED 只读态，防止重复提单。 */
function handleTicketCreated(ticket: CsTicketSummary): void {
  const session = sessions.value.find((s) => s.id === (ticket.sessionId ?? currentSessionId.value))
  if (session) {
    session.status = 'ESCALATED'
    session.ticketId = ticket.id
    session.ticketNo = ticket.ticketNo
    session.updatedAt = ticket.updatedAt
  }
  emit('ticket-created', ticket)
}

watch(effectiveLoggedIn, (logged) => {
  if (logged) {
    void initializeData()
  } else {
    stopStreaming()
    sessions.value = []
    messages.value = []
    currentSessionId.value = ''
  }
})

defineExpose({
  reloadAll: initializeData,
})

onMounted(() => {
  syncViewport(true)
  window.addEventListener('resize', () => syncViewport(false))
  if (effectiveLoggedIn.value) {
    void initializeData()
  }
})

onBeforeUnmount(() => {
  stopStreaming()
  window.removeEventListener('pointermove', onWindowPointerMove)
  window.removeEventListener('pointerup', onWindowPointerUp)
})
</script>

<style scoped>
.cs-widget-root {
  position: fixed;
  inset: 0;
  pointer-events: none;
  z-index: 2000;
}

.cs-fab {
  position: fixed;
  pointer-events: auto;
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border: 0;
  border-radius: 50%;
  background: var(--ss-navy);
  color: var(--ss-bg);
  cursor: grab;
  user-select: none;
  touch-action: none;
  box-shadow: var(--ss-shadow-pop);
  transition: background-color var(--ss-dur) var(--ss-ease), transform var(--ss-dur) var(--ss-ease);
}

.cs-fab:hover {
  background: var(--ss-navy-hover);
  transform: translateY(-2px);
}

.cs-fab.is-open {
  background: var(--ss-ink);
}

.cs-fab.is-dragging {
  cursor: grabbing;
  transform: scale(1.05);
}

.cs-panel {
  position: fixed;
  pointer-events: auto;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-lg);
  background: var(--ss-bg);
  box-shadow: var(--ss-shadow-pop);
  overflow: hidden;
}

.cs-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 12px 12px 16px;
  border-bottom: 1px solid var(--ss-line);
  background: var(--ss-bg);
}

.cs-head-brand {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.cs-head-avatar {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 50%;
  background: var(--ss-navy);
  color: var(--ss-bg);
}

.cs-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--ss-ink);
}

.cs-head-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
}

.cs-icon-btn {
  display: grid;
  place-items: center;
  width: 30px;
  height: 30px;
  border: 0;
  border-radius: var(--ss-r-sm);
  background: transparent;
  color: var(--ss-muted);
  cursor: pointer;
  transition: background-color var(--ss-dur) var(--ss-ease), color var(--ss-dur) var(--ss-ease);
}

.cs-icon-btn:hover {
  background: var(--ss-fill);
  color: var(--ss-ink);
}

.cs-history-menu {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 320px;
  overflow-y: auto;
}

.cs-history-title {
  padding: 2px 6px 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--ss-muted);
  border-bottom: 1px solid var(--ss-line);
}

.cs-history-empty {
  padding: 18px 8px;
  text-align: center;
  font-size: 12px;
  color: var(--ss-subtle);
}

.cs-history-item {
  width: 100%;
  text-align: left;
  border: 0;
  border-radius: var(--ss-r-sm);
  background: transparent;
  padding: 8px 10px;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 3px;
  transition: background-color var(--ss-dur) var(--ss-ease);
}

.cs-history-item:hover {
  background: var(--ss-fill);
}

.cs-history-item.is-active {
  background: var(--ss-teal-soft);
}

.cs-history-item-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.cs-history-item-title {
  font-size: 13px;
  font-weight: 500;
  color: var(--ss-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cs-history-tag {
  flex-shrink: 0;
  font-size: 11px;
  padding: 1px 6px;
  border-radius: var(--ss-r-badge);
  background: var(--ss-fill);
  color: var(--ss-muted);
}

.cs-history-time {
  font-size: 11px;
  color: var(--ss-subtle);
}

.cs-login-gate {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 28px;
  text-align: center;
  gap: 10px;
}

.gate-icon {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: 50%;
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
}

.cs-login-gate h3 {
  margin: 4px 0 0;
  font-size: 16px;
  color: var(--ss-ink);
}

.cs-login-gate p {
  margin: 0 0 8px;
  font-size: 13px;
  line-height: 1.6;
  color: var(--ss-muted);
}

.cs-msg-area {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px;
  background: var(--ss-bg);
}

/* 新对话专属：3 条竖排快捷提问 */
.cs-starter-list {
  margin-top: 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.cs-starter-item {
  width: 100%;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 13px;
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-md);
  background: var(--ss-bg-soft);
  color: var(--ss-ink-2);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
  transition: border-color var(--ss-dur) var(--ss-ease), background-color var(--ss-dur) var(--ss-ease);
}

.cs-starter-item:hover:not(:disabled) {
  border-color: var(--ss-navy);
  background: var(--ss-bg);
  color: var(--ss-ink);
}

.cs-starter-arrow {
  color: var(--ss-subtle);
  flex-shrink: 0;
}

/* 一体化圆角大输入框 */
.cs-composer-wrap {
  padding: 10px 14px 14px;
  background: var(--ss-bg);
}

.cs-composer-box {
  display: flex;
  flex-direction: column;
  border: 1px solid var(--ss-line-strong);
  border-radius: 16px;
  background: var(--ss-bg);
  padding: 10px 12px 8px;
  transition: border-color var(--ss-dur) var(--ss-ease), box-shadow var(--ss-dur) var(--ss-ease);
}

.cs-composer-box:focus-within {
  border-color: var(--ss-navy);
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--ss-navy) 10%, transparent);
}

.cs-composer-input {
  width: 100%;
  min-height: 52px;
  max-height: 132px;
  border: 0;
  outline: 0;
  resize: none;
  overflow-y: hidden;
  background: transparent;
  color: var(--ss-ink);
  font-family: inherit;
  font-size: 14px;
  line-height: 1.55;
}

.cs-composer-input::placeholder {
  color: var(--ss-subtle);
}

.cs-composer-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 6px;
}

.cs-composer-hint {
  font-size: 11px;
  color: var(--ss-subtle);
}

.cs-send-btn {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  border: 0;
  border-radius: 50%;
  background: var(--ss-navy);
  color: var(--ss-bg);
  cursor: pointer;
  transition: background-color var(--ss-dur) var(--ss-ease), opacity var(--ss-dur) var(--ss-ease);
}

.cs-send-btn:hover:not(:disabled) {
  background: var(--ss-navy-hover);
}

.cs-send-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.cs-send-btn.is-stop {
  background: var(--ss-danger);
}

.cs-stop-square {
  width: 10px;
  height: 10px;
  border-radius: 2px;
  background: var(--ss-bg);
}

/* 已转工单锁定栏 */
.cs-locked-bar {
  padding: 12px 14px 14px;
  border-top: 1px solid var(--ss-line);
  background: var(--ss-bg-soft);
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.cs-locked-text {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--ss-ink-2);
}

.cs-locked-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.cs-pop-enter-active,
.cs-pop-leave-active {
  transition: opacity 0.18s var(--ss-ease), transform 0.18s var(--ss-ease);
}

.cs-pop-enter-from,
.cs-pop-leave-to {
  opacity: 0;
  transform: translateY(8px);
}
</style>
