<template>
  <section class="cs-admin-page">
    <header class="cs-admin-head">
      <div>
        <h2 class="cs-admin-title">客服运营洞察与知识闭环</h2>
        <p class="cs-admin-sub">
          基于近 {{ overview?.days ?? 7 }} 天真实会话统计解决率与意图分布，并将 AI 拒答 / 用户点踩问题一键沉淀为标准 FAQ。
        </p>
      </div>
      <el-button :loading="loading" @click="refreshAll">
        <Icon name="refresh-cw" :size="14" />
        <span class="cs-btn-gap">刷新数据</span>
      </el-button>
    </header>

    <!-- 核心指标卡 -->
    <div v-if="overview" class="cs-kpi-grid" v-loading="loading">
      <div class="cs-kpi-card">
        <span class="cs-kpi-label">总咨询会话 / 提问轮次</span>
        <strong class="cs-kpi-value">{{ overview.totalSessions }} / {{ overview.totalQueries }}</strong>
        <span class="cs-kpi-note">平均响应耗时 {{ overview.avgLatencyMs }} ms</span>
      </div>
      <div class="cs-kpi-card">
        <span class="cs-kpi-label">估算首次解决率 (FCR)</span>
        <strong class="cs-kpi-value is-good">{{ toPercent(overview.estimatedFcr) }}</strong>
        <span class="cs-kpi-note">无需转人工且未点踩的会话占比</span>
      </div>
      <div class="cs-kpi-card">
        <span class="cs-kpi-label">用户满意度</span>
        <strong class="cs-kpi-value">{{ toPercent(overview.satisfactionRate) }}</strong>
        <span class="cs-kpi-note">「有用」评价占总反馈比例</span>
      </div>
      <div class="cs-kpi-card">
        <span class="cs-kpi-label">转人工率 / 拒答率</span>
        <strong class="cs-kpi-value is-warn">
          {{ toPercent(overview.escalationRate) }} / {{ toPercent(overview.refusalRate) }}
        </strong>
        <span class="cs-kpi-note">偏高时优先补充下方待优化问题</span>
      </div>
    </div>

    <!-- 意图分布条 -->
    <section v-if="overview" class="cs-panel">
      <h3 class="cs-panel-title">提问意图路由分布</h3>
      <div class="cs-intent-bars">
        <div v-for="entry in intentRows" :key="entry.key" class="cs-intent-row">
          <div class="cs-intent-label">
            <span>{{ entry.label }}</span>
            <span class="cs-mono-num">{{ entry.count }} 次（{{ entry.percent }}%）</span>
          </div>
          <div class="cs-bar-track">
            <div class="cs-bar-fill" :style="{ width: `${entry.percent}%` }" />
          </div>
        </div>
      </div>
    </section>

    <!-- 待优化问题清单（AI 拒答 + 用户点踩） -->
    <section class="cs-panel" v-loading="loadingUnsolved">
      <div class="cs-panel-head">
        <div>
          <h3 class="cs-panel-title">待优化问题清单（AI 拒答 / 用户点踩）</h3>
          <p class="cs-panel-sub">把高频答不上来的问题直接沉淀为 FAQ，形成检索知识库飞轮闭环。</p>
        </div>
        <el-radio-group v-model="unsolvedFilter" size="small" @change="loadUnsolved">
          <el-radio-button value="">全部</el-radio-button>
          <el-radio-button value="REFUSAL">AI 拒答</el-radio-button>
          <el-radio-button value="DISLIKE">用户点踩</el-radio-button>
        </el-radio-group>
      </div>

      <el-table :data="unsolvedItems" row-key="id" empty-text="当前筛选下暂无待优化问题">
        <el-table-column label="来源类型" width="110">
          <template #default="{ row }">
            <span class="cs-type-badge" :class="row.type === 'REFUSAL' ? 'is-refusal' : 'is-dislike'">
              {{ row.type === 'REFUSAL' ? 'AI 拒答' : '用户点踩' }}
            </span>
          </template>
        </el-table-column>

        <el-table-column label="用户原问" prop="question" min-width="200" />

        <el-table-column label="当时回答 / 反馈" min-width="260">
          <template #default="{ row }">
            <div class="cs-unsolved-answer">{{ row.answer }}</div>
            <div v-if="row.comment" class="cs-unsolved-comment">用户备注：{{ row.comment }}</div>
          </template>
        </el-table-column>

        <el-table-column label="时间" width="160">
          <template #default="{ row }">
            <span class="cs-time-text">{{ formatDateTime(row.createdAt) }}</span>
          </template>
        </el-table-column>

        <el-table-column label="知识闭环" width="145" fixed="right">
          <template #default="{ row }">
            <span v-if="row.distilledFaqId" class="cs-distilled-tag">
              <Icon name="check-circle" :size="13" />
              <span>已沉淀 FAQ</span>
            </span>
            <el-button v-else size="small" type="primary" plain @click="openDistillDialog(row)">
              一键沉淀 FAQ
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </section>

    <!-- 一键沉淀为 FAQ 弹窗 -->
    <el-dialog v-model="distillDialogVisible" title="一键沉淀为标准 FAQ" width="520px" destroy-on-close>
      <el-form label-position="top">
        <el-form-item label="标准问法" :error="distillErrors.question" required>
          <el-input v-model="distillForm.question" maxlength="120" show-word-limit />
        </el-form-item>
        <el-form-item label="补充标准答复" :error="distillErrors.answer" required>
          <el-input
            v-model="distillForm.answer"
            type="textarea"
            :rows="5"
            maxlength="2000"
            show-word-limit
            placeholder="填写准确官方答复，提交后自动加入标准 FAQ 列表并标记本条问题已沉淀"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="distillDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingFaq" @click="handleDistill">确认沉淀</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'
import {
  createAdminCsFaq,
  formatCsError,
  getAdminCsInsightsOverview,
  listAdminCsUnsolved,
} from '@/features/cs/api'
import type { CsInsightsOverview, CsIntent, CsUnsolvedItem } from '@/features/cs/types'
import { ApiError } from '@/http'
import { formatDateTime } from '@/utils/date'

const loading = ref(false)
const loadingUnsolved = ref(false)
const overview = ref<CsInsightsOverview | null>(null)
const unsolvedFilter = ref<'' | 'REFUSAL' | 'DISLIKE'>('')
const unsolvedItems = ref<CsUnsolvedItem[]>([])

const distillDialogVisible = ref(false)
const activeSourceMessageId = ref<string | null>(null)
const savingFaq = ref(false)
const distillForm = reactive({ question: '', answer: '' })
const distillErrors = reactive<{ question: string; answer: string }>({ question: '', answer: '' })

const INTENT_LABELS: Record<CsIntent, string> = {
  RAG_QA: '知识库文档问答 (RAG_QA)',
  TOOL_QUERY: '实时业务工具查询 (TOOL_QUERY)',
  ESCALATE_SUGGEST: '转人工工单引导 (ESCALATE_SUGGEST)',
  GUARDRAIL_REJECT: '越界护栏拒答 (GUARDRAIL_REJECT)',
}

/** 计算意图分布百分比列表。 */
const intentRows = computed(() => {
  if (!overview.value) return []
  const dist = overview.value.intentDistribution
  const keys: CsIntent[] = ['RAG_QA', 'TOOL_QUERY', 'ESCALATE_SUGGEST', 'GUARDRAIL_REJECT']
  const total = keys.reduce((sum, key) => sum + (dist[key] ?? 0), 0) || 1
  return keys.map((key) => {
    const count = dist[key] ?? 0
    return {
      key,
      label: INTENT_LABELS[key],
      count,
      percent: Math.round((count / total) * 100),
    }
  })
})

function toPercent(value: number): string {
  return `${Math.round(value * 100)}%`
}

async function loadOverview(): Promise<void> {
  loading.value = true
  try {
    overview.value = await getAdminCsInsightsOverview(7)
  } catch (error) {
    ElMessage.error(formatCsError(error, '加载运营洞察失败'))
  } finally {
    loading.value = false
  }
}

async function loadUnsolved(): Promise<void> {
  loadingUnsolved.value = true
  try {
    unsolvedItems.value = await listAdminCsUnsolved(unsolvedFilter.value || undefined)
  } catch (error) {
    ElMessage.error(formatCsError(error, '加载待优化清单失败'))
  } finally {
    loadingUnsolved.value = false
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([loadOverview(), loadUnsolved()])
}

function openDistillDialog(item: CsUnsolvedItem): void {
  activeSourceMessageId.value = item.messageId
  distillForm.question = item.question
  distillForm.answer = ''
  distillErrors.question = ''
  distillErrors.answer = ''
  distillDialogVisible.value = true
}

/** 提交沉淀 FAQ 并通过 sourceMessageId 关联原待优化消息。 */
async function handleDistill(): Promise<void> {
  if (!activeSourceMessageId.value) return
  distillErrors.question = ''
  distillErrors.answer = ''
  savingFaq.value = true
  try {
    await createAdminCsFaq({
      question: distillForm.question.trim(),
      answer: distillForm.answer.trim(),
      sourceMessageId: activeSourceMessageId.value,
    })
    distillDialogVisible.value = false
    ElMessage.success('已成功沉淀为 FAQ，可到「知识库管理 → 标准 FAQ」查看')
    await loadUnsolved()
  } catch (error) {
    if (error instanceof ApiError && error.errors) {
      distillErrors.question = error.errors.question ?? ''
      distillErrors.answer = error.errors.answer ?? ''
    }
    ElMessage.error(formatCsError(error, '沉淀 FAQ 失败'))
  } finally {
    savingFaq.value = false
  }
}

onMounted(() => {
  void refreshAll()
})

defineExpose({
  refresh: refreshAll,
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

.cs-btn-gap {
  margin-left: 5px;
}

.cs-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
}

.cs-kpi-card {
  background: var(--ss-bg);
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-lg);
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.cs-kpi-label {
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-kpi-value {
  font-size: 24px;
  font-weight: 700;
  color: var(--ss-ink);
  font-family: var(--ss-font-mono);
}

.cs-kpi-value.is-good {
  color: var(--ss-success);
}

.cs-kpi-value.is-warn {
  color: var(--ss-warning);
}

.cs-kpi-note {
  font-size: 12px;
  color: var(--ss-subtle);
}

.cs-panel {
  background: var(--ss-bg);
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-lg);
  padding: 16px 18px;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.cs-panel-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  flex-wrap: wrap;
}

.cs-panel-title {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--ss-ink);
}

.cs-panel-sub {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-intent-bars {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.cs-intent-row {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.cs-intent-label {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  color: var(--ss-ink-2);
}

.cs-mono-num {
  font-family: var(--ss-font-mono);
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-bar-track {
  height: 8px;
  border-radius: var(--ss-r-pill);
  background: var(--ss-fill);
  overflow: hidden;
}

.cs-bar-fill {
  height: 100%;
  border-radius: var(--ss-r-pill);
  background: var(--ss-navy);
  transition: width 0.3s var(--ss-ease);
}

.cs-type-badge {
  font-size: 11px;
  font-weight: 600;
  padding: 2px 8px;
  border-radius: var(--ss-r-badge);
}

.cs-type-badge.is-refusal {
  background: color-mix(in srgb, var(--ss-warning) 14%, var(--ss-bg));
  color: var(--ss-warning);
}

.cs-type-badge.is-dislike {
  background: color-mix(in srgb, var(--ss-danger) 12%, var(--ss-bg));
  color: var(--ss-danger);
}

.cs-unsolved-answer {
  font-size: 13px;
  color: var(--ss-ink-2);
  line-height: 1.5;
}

.cs-unsolved-comment {
  margin-top: 4px;
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-time-text {
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-distilled-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  font-weight: 600;
  color: var(--ss-success);
}

@media (max-width: 1024px) {
  .cs-kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
