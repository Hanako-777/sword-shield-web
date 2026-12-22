<template>
  <el-drawer
    v-model="visible"
    title="引用来源原文"
    size="420px"
    append-to-body
    destroy-on-close
  >
    <div v-if="resource" class="source-drawer">
      <div class="source-head">
        <span class="ss-badge">{{ sourceTypeLabel(resource.sourceType) }}</span>
        <span class="source-score">匹配度 {{ Math.round(resource.score * 100) }}%</span>
      </div>

      <h3 class="source-title">{{ resource.docTitle }}</h3>
      <p class="source-locator">
        <Icon name="map-pin" :size="14" />
        <span>{{ resource.locator }}</span>
      </p>

      <div class="source-snippet-box">
        <div class="snippet-label">本次命中的原文片段</div>
        <p class="snippet-text">{{ resource.snippet }}</p>
      </div>

      <div v-if="resource.sourceType === 'PDF'" class="source-pdf-actions">
        <el-button type="primary" :loading="opening" @click="openPdfOriginal">
          <Icon name="eye" :size="15" />
          <span>打开原 PDF{{ resource.pageNum ? `（第 ${resource.pageNum} 页）` : '' }}</span>
        </el-button>
        <p class="pdf-hint">通过临时预签名链接打开原文件，浏览器自动定位至对应页码。</p>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'
import { formatCsError, getCsDocumentPreviewUrl } from '@/features/cs/api'
import type { CsRequestAuth, CsRetrieverResource, CsSourceType } from '@/features/cs/types'

const visible = defineModel<boolean>('visible', { default: false })

const props = defineProps<{
  resource: CsRetrieverResource | null
  requestAuth?: CsRequestAuth
}>()

const opening = ref(false)

function sourceTypeLabel(type: CsSourceType): string {
  if (type === 'PDF') return 'PDF 文档'
  if (type === 'MARKDOWN') return '规则手册'
  return '官方 FAQ'
}

async function openPdfOriginal(): Promise<void> {
  if (!props.resource) return
  opening.value = true
  try {
    // 1. 动态获取短期预览地址，避免在数据库或快照里持久化过期链接。
    const { url } = await getCsDocumentPreviewUrl(props.resource.docId, props.requestAuth)
    const targetUrl = props.resource.pageNum ? `${url}#page=${props.resource.pageNum}` : url
    window.open(targetUrl, '_blank', 'noopener,noreferrer')
  } catch (error: unknown) {
    ElMessage.error(formatCsError(error, '获取 PDF 预览链接失败'))
  } finally {
    opening.value = false
  }
}
</script>

<style scoped>
.source-drawer {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.source-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.source-score {
  font-size: 12px;
  font-weight: 500;
  color: var(--ss-teal-ink);
}

.source-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ss-ink);
  line-height: 1.4;
}

.source-locator {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: var(--ss-muted);
}

.source-snippet-box {
  padding: 14px;
  border-radius: var(--ss-r-md);
  background: var(--ss-bg-soft);
  border: 1px solid var(--ss-line);
}

.snippet-label {
  font-size: 12px;
  color: var(--ss-subtle);
  margin-bottom: 8px;
}

.snippet-text {
  font-size: 14px;
  line-height: 1.75;
  color: var(--ss-ink);
  white-space: pre-wrap;
}

.source-pdf-actions {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding-top: 6px;
}

.source-pdf-actions :deep(.el-button) {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  align-self: flex-start;
}

.pdf-hint {
  font-size: 12px;
  color: var(--ss-subtle);
}
</style>
