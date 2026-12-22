<template>
  <el-dialog
    v-model="visible"
    title="提交人工工单"
    width="480px"
    append-to-body
    destroy-on-close
  >
    <div v-loading="draftLoading" class="ticket-dialog-body">
      <div class="ai-summary-preview">
        <div class="summary-head">
          <Icon name="cpu" :size="14" />
          <span>AI 已自动整理对话摘要（将随原始对话一并附给客服）</span>
        </div>
        <p class="summary-content">{{ form.aiSummary || '正在根据对话生成摘要...' }}</p>
      </div>

      <el-form label-position="top" class="ticket-form" @submit.prevent="handleSubmit">
        <el-form-item label="工单标题" :error="fieldErrors.title" required>
          <el-input v-model="form.title" maxlength="120" placeholder="请简述您的问题" />
        </el-form-item>

        <el-form-item label="问题分类" :error="fieldErrors.category" required>
          <el-select v-model="form.category" style="width: 100%">
            <el-option label="票务与支付" value="TICKET_PAYMENT" />
            <el-option label="活动报名与核验" value="REGISTRATION" />
            <el-option label="大会日程与场次" value="SCHEDULE" />
            <el-option label="其他会务咨询" value="OTHER" />
          </el-select>
        </el-form-item>

        <el-form-item label="补充说明" :error="fieldErrors.content" required>
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="3"
            maxlength="1000"
            show-word-limit
            placeholder="请补充订单号、联系方式或具体情况，便于客服快速处理..."
          />
        </el-form-item>
      </el-form>
    </div>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="submitting" :disabled="draftLoading" @click="handleSubmit">
        确认提交工单
      </el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'
import { createCsTicket, draftCsTicket, formatCsError } from '@/features/cs/api'
import type { CsRequestAuth, CsTicketCategory, CsTicketSummary } from '@/features/cs/types'
import { ApiError } from '@/http'

const visible = defineModel<boolean>('visible', { default: false })

const props = defineProps<{
  sessionId: string | null
  requestAuth?: CsRequestAuth
}>()

const emit = defineEmits<{
  created: [ticket: CsTicketSummary]
}>()

const draftLoading = ref(false)
const submitting = ref(false)
const fieldErrors = reactive<Record<string, string>>({})

const form = reactive<{
  title: string
  category: CsTicketCategory
  aiSummary: string
  content: string
}>({
  title: '',
  category: 'OTHER',
  aiSummary: '',
  content: '',
})

function clearFieldErrors(): void {
  for (const key of Object.keys(fieldErrors)) {
    delete fieldErrors[key]
  }
}

watch(visible, async (open) => {
  if (!open) return
  clearFieldErrors()
  form.title = ''
  form.category = 'OTHER'
  form.aiSummary = ''
  form.content = ''

  if (!props.sessionId) {
    form.aiSummary = '用户从工单入口主动发起咨询。'
    return
  }

  // 1. 弹窗打开时请求 AI 预填工单标题、分类和对话摘要，让用户核对后再提交。
  draftLoading.value = true
  try {
    const draft = await draftCsTicket(props.sessionId, props.requestAuth)
    form.title = draft.title
    form.category = draft.category
    form.aiSummary = draft.aiSummary
  } catch (error: unknown) {
    ElMessage.error(formatCsError(error, '自动生成工单摘要失败，您仍可手动填写提交'))
    form.aiSummary = 'AI 摘要生成失败，请查看附带的原始对话记录。'
  } finally {
    draftLoading.value = false
  }
})

async function handleSubmit(): Promise<void> {
  if (!props.sessionId) {
    ElMessage.warning('请先在大会助手中发起对话后再提交人工工单')
    return
  }
  clearFieldErrors()
  submitting.value = true
  try {
    const created = await createCsTicket(
      {
        sessionId: props.sessionId,
        title: form.title,
        category: form.category,
        aiSummary: form.aiSummary,
        content: form.content,
      },
      props.requestAuth,
    )
    ElMessage.success(`工单 ${created.ticketNo} 已提交，管理员回复后将亮起红点提醒`)
    visible.value = false
    emit('created', created)
  } catch (error: unknown) {
    // 2. 400 表单校验失败按 errors 回填字段级错误，其余异常弹统一提示（5xx 带 traceId）。
    if (error instanceof ApiError && error.errors) {
      Object.assign(fieldErrors, error.errors)
    }
    ElMessage.error(formatCsError(error, '提交工单失败，请稍后重试'))
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.ticket-dialog-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.ai-summary-preview {
  padding: 12px 14px;
  border-radius: var(--ss-r-md);
  background: var(--ss-bg-soft);
  border: 1px solid var(--ss-line);
}

.summary-head {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--ss-navy);
  margin-bottom: 6px;
}

.summary-content {
  font-size: 13px;
  line-height: 1.6;
  color: var(--ss-ink-2);
}

.ticket-form :deep(.el-form-item) {
  margin-bottom: 14px;
}
</style>
