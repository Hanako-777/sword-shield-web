<template>
  <section class="cs-admin-page">
    <header class="cs-admin-head">
      <div>
        <h2 class="cs-admin-title">客服工单处理台</h2>
        <p class="cs-admin-sub">
          与前台「我的工单」共用同一套气泡详情视图；提交回复后状态切为「已答复」并自动点亮参会者头像红点。
        </p>
      </div>
      <div class="cs-admin-filters">
        <el-select v-model="statusFilter" style="width: 132px" @change="loadTickets">
          <el-option label="全部状态" value="" />
          <el-option label="待处理 (OPEN)" value="OPEN" />
          <el-option label="已答复 (REPLIED)" value="REPLIED" />
          <el-option label="已关闭 (CLOSED)" value="CLOSED" />
        </el-select>
        <el-select v-model="categoryFilter" style="width: 140px" @change="loadTickets">
          <el-option label="全部分类" value="" />
          <el-option label="票务与支付" value="TICKET_PAYMENT" />
          <el-option label="活动报名" value="REGISTRATION" />
          <el-option label="大会日程" value="SCHEDULE" />
          <el-option label="其他问题" value="OTHER" />
        </el-select>
        <el-button :loading="loadingList" @click="loadTickets">
          <Icon name="refresh-cw" :size="14" />
          <span class="cs-btn-gap">刷新</span>
        </el-button>
      </div>
    </header>

    <div class="cs-ticket-split">
      <!-- 左侧工单列表 -->
      <aside v-loading="loadingList" class="cs-ticket-list-pane">
        <div v-if="!loadingList && tickets.length === 0" class="cs-empty-pane">
          <Icon name="ticket" :size="26" />
          <p>当前筛选条件下暂无工单</p>
        </div>

        <button
          v-for="item in tickets"
          :key="item.id"
          type="button"
          class="cs-ticket-row"
          :class="{ 'is-active': selectedTicketId === item.id }"
          @click="selectTicket(item.id)"
        >
          <div class="cs-ticket-row-top">
            <span class="cs-ticket-no">{{ item.ticketNo }}</span>
            <span class="cs-status-tag" :class="`is-${item.status.toLowerCase()}`">
              {{ statusText(item.status) }}
            </span>
          </div>
          <div class="cs-ticket-row-title">{{ item.title }}</div>
          <div class="cs-ticket-row-meta">
            <span>{{ item.username }} · {{ categoryText(item.category) }}</span>
            <span>{{ formatDateTime(item.updatedAt) }}</span>
          </div>
        </button>
      </aside>

      <!-- 右侧工单处理详情：与前台共用 CsTicketDetailView -->
      <main v-loading="loadingDetail" class="cs-ticket-detail-pane">
        <div v-if="!detail && !loadingDetail" class="cs-empty-pane">
          <Icon name="message-circle" :size="28" />
          <p>点击左侧工单查看 AI 摘要、原对话记录并进行回复</p>
        </div>

        <CsTicketDetailView v-else-if="detail" :detail="detail" viewer-role="ADMIN" show-user>
          <template #header-actions>
            <el-button size="small" @click="openFaqDialog">
              <Icon name="book-open" :size="14" />
              <span class="cs-btn-gap">沉淀为 FAQ</span>
            </el-button>
            <el-button
              v-if="detail.ticket.status !== 'CLOSED'"
              size="small"
              type="danger"
              plain
              :loading="closing"
              @click="handleCloseTicket"
            >
              关闭工单
            </el-button>
          </template>

          <template #footer>
            <div v-if="detail.ticket.status !== 'CLOSED'" class="cs-reply-composer">
              <div class="cs-composer-box">
                <textarea
                  v-model="replyText"
                  rows="3"
                  maxlength="2000"
                  class="cs-composer-textarea"
                  placeholder="输入官方处理结果或回复内容；提交后工单变为「已答复」并通知参会者..."
                  @keydown.enter.exact.prevent="handleReply"
                />
                <div class="cs-reply-foot">
                  <span class="cs-reply-hint">Enter 提交回复 · Shift+Enter 换行；提交后参会者头像将亮起未读红点</span>
                  <el-button
                    type="primary"
                    size="small"
                    :loading="replying"
                    :disabled="!replyText.trim()"
                    @click="handleReply"
                  >
                    <Icon name="send" :size="13" />
                    <span class="cs-btn-gap">提交回复</span>
                  </el-button>
                </div>
              </div>
            </div>
            <div v-else class="cs-closed-banner">
              <Icon name="check-circle" :size="15" />
              <span>该工单已于 {{ formatDateTime(detail.ticket.closedAt) }} 关闭，仅保留归档查阅。</span>
            </div>
          </template>
        </CsTicketDetailView>
      </main>
    </div>

    <!-- 一键沉淀为 FAQ 弹窗 -->
    <el-dialog v-model="faqDialogVisible" title="从工单沉淀为标准 FAQ" width="520px" destroy-on-close>
      <el-form label-position="top">
        <el-form-item label="标准问法" :error="faqErrors.question" required>
          <el-input v-model="faqForm.question" maxlength="120" show-word-limit />
        </el-form-item>
        <el-form-item label="标准答复" :error="faqErrors.answer" required>
          <el-input v-model="faqForm.answer" type="textarea" :rows="5" maxlength="2000" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="faqDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingFaq" @click="handleSaveFaq">确认入库</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'
import CsTicketDetailView from '@/features/cs/components/CsTicketDetailView.vue'
import {
  closeAdminCsTicket,
  createAdminCsFaq,
  formatCsError,
  getAdminCsTicketDetail,
  listAdminCsTickets,
  replyAdminCsTicket,
} from '@/features/cs/api'
import type { CsTicketCategory, CsTicketDetail, CsTicketStatus, CsTicketSummary } from '@/features/cs/types'
import { ApiError } from '@/http'
import { formatDateTime } from '@/utils/date'

const emit = defineEmits<{
  'ticket-updated': []
}>()

const statusFilter = ref<CsTicketStatus | ''>('')
const categoryFilter = ref<CsTicketCategory | ''>('')
const loadingList = ref(false)
const loadingDetail = ref(false)
const replying = ref(false)
const closing = ref(false)

const tickets = ref<CsTicketSummary[]>([])
const selectedTicketId = ref<string | null>(null)
const detail = ref<CsTicketDetail | null>(null)
const replyText = ref('')

const faqDialogVisible = ref(false)
const savingFaq = ref(false)
const faqForm = reactive({ question: '', answer: '' })
const faqErrors = reactive<{ question: string; answer: string }>({ question: '', answer: '' })

/** 加载后台工单列表，并保持或自动选中第一条。 */
async function loadTickets(): Promise<void> {
  loadingList.value = true
  try {
    // 1. 按当前状态与分类筛选拉取工单列表。
    tickets.value = await listAdminCsTickets({
      status: statusFilter.value,
      category: categoryFilter.value,
    })

    // 2. 若当前未选中或选中项已被筛选过滤，则自动选中首条工单。
    const exists = tickets.value.some((item) => item.id === selectedTicketId.value)
    if (!exists) {
      selectedTicketId.value = tickets.value[0]?.id ?? null
    }
    if (selectedTicketId.value) {
      await loadDetail(selectedTicketId.value)
    } else {
      detail.value = null
    }
  } catch (error) {
    ElMessage.error(formatCsError(error, '加载工单列表失败'))
  } finally {
    loadingList.value = false
  }
}

/** 加载指定工单完整详情（含 AI 原对话与人工留言）。 */
async function loadDetail(ticketId: string): Promise<void> {
  loadingDetail.value = true
  try {
    detail.value = await getAdminCsTicketDetail(ticketId)
  } catch (error) {
    ElMessage.error(formatCsError(error, '加载工单详情失败'))
  } finally {
    loadingDetail.value = false
  }
}

/** 切换左侧选中的工单。 */
function selectTicket(ticketId: string): void {
  if (selectedTicketId.value === ticketId && detail.value) return
  selectedTicketId.value = ticketId
  replyText.value = ''
  void loadDetail(ticketId)
}

/** 提交管理员答复，切换状态为 REPLIED 并通知父容器刷新。 */
async function handleReply(): Promise<void> {
  if (!detail.value || replying.value) return
  const content = replyText.value.trim()
  if (!content) return

  replying.value = true
  try {
    await replyAdminCsTicket(detail.value.ticket.id, content)
    replyText.value = ''
    ElMessage.success('回复已提交，工单状态已更新为「已答复」并点亮参会者未读红点')
    await loadTickets()
    emit('ticket-updated')
  } catch (error) {
    ElMessage.error(formatCsError(error, '提交回复失败'))
  } finally {
    replying.value = false
  }
}

/** 管理员关闭当前工单。 */
async function handleCloseTicket(): Promise<void> {
  if (!detail.value || closing.value) return
  try {
    await ElMessageBox.confirm('关闭后参会者与管理员均无法继续追问，确认关闭该工单？', '确认关闭工单', {
      type: 'warning',
      confirmButtonText: '确认关闭',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }

  closing.value = true
  try {
    await closeAdminCsTicket(detail.value.ticket.id)
    ElMessage.success('工单已关闭')
    await loadTickets()
    emit('ticket-updated')
  } catch (error) {
    ElMessage.error(formatCsError(error, '关闭工单失败'))
  } finally {
    closing.value = false
  }
}

/** 打开“沉淀为 FAQ”弹窗，并自动带入工单标题和最新一条管理员答复。 */
function openFaqDialog(): void {
  if (!detail.value) return
  const latestAdminReply = [...detail.value.ticketMessages].reverse().find((m) => m.senderRole === 'ADMIN')
  faqForm.question = detail.value.ticket.title
  faqForm.answer = latestAdminReply?.content ?? ''
  faqErrors.question = ''
  faqErrors.answer = ''
  faqDialogVisible.value = true
}

/** 保存沉淀的 FAQ，失败时按 ApiError.errors 回填字段错误。 */
async function handleSaveFaq(): Promise<void> {
  if (!detail.value) return
  faqErrors.question = ''
  faqErrors.answer = ''

  savingFaq.value = true
  try {
    await createAdminCsFaq({
      question: faqForm.question.trim(),
      answer: faqForm.answer.trim(),
      sourceTicketId: detail.value.ticket.id,
    })
    faqDialogVisible.value = false
    ElMessage.success('已沉淀到标准 FAQ 知识库，前台后续提问可直接命中')
  } catch (error) {
    if (error instanceof ApiError && error.errors) {
      faqErrors.question = error.errors.question ?? ''
      faqErrors.answer = error.errors.answer ?? ''
    }
    ElMessage.error(formatCsError(error, '沉淀 FAQ 失败'))
  } finally {
    savingFaq.value = false
  }
}

function statusText(status: CsTicketStatus): string {
  switch (status) {
    case 'OPEN':
      return '待处理'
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
  void loadTickets()
})

defineExpose({
  refresh: loadTickets,
})
</script>

<style scoped>
.cs-admin-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.cs-admin-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-end;
  gap: 16px;
  flex-wrap: wrap;
}

.cs-admin-title {
  margin: 0;
  font-size: 20px;
  font-weight: 700;
  color: var(--ss-ink);
}

.cs-admin-sub {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--ss-muted);
}

.cs-admin-filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.cs-btn-gap {
  margin-left: 5px;
}

.cs-ticket-split {
  display: grid;
  grid-template-columns: 330px minmax(0, 1fr);
  gap: 16px;
  height: clamp(600px, calc(100vh - 190px), 760px);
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

.cs-reply-composer {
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

.cs-reply-foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  margin-top: 6px;
  flex-wrap: wrap;
}

.cs-reply-hint {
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
  min-height: 240px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  color: var(--ss-muted);
  font-size: 13px;
  padding: 24px;
  text-align: center;
}

@media (max-width: 960px) {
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
