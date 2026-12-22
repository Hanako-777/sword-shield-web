<template>
  <section class="cs-admin-page">
    <header class="cs-admin-head">
      <div>
        <h2 class="cs-admin-title">RAG 知识库与 FAQ 管理</h2>
        <p class="cs-admin-sub">
          管理 PDF / Markdown / TXT 静态资料与高优先级标准 FAQ；上传文档返回 202 异步切片并自动轮询状态。
        </p>
      </div>
      <div class="cs-admin-actions">
        <input
          ref="fileInputRef"
          type="file"
          class="cs-hidden-input"
          accept=".pdf,.md,.markdown,.txt"
          @change="handleFilePicked"
        />
        <el-button v-if="activeTab === 'docs'" type="primary" :loading="uploading" @click="triggerFilePicker">
          <Icon name="upload" :size="14" />
          <span class="cs-btn-gap">上传知识文档</span>
        </el-button>
        <el-button v-else type="primary" @click="openCreateFaq">
          <Icon name="plus" :size="14" />
          <span class="cs-btn-gap">新增标准 FAQ</span>
        </el-button>
        <el-button :loading="loadingDocs || loadingFaqs" @click="refreshAll">
          <Icon name="refresh-cw" :size="14" />
          <span class="cs-btn-gap">刷新</span>
        </el-button>
      </div>
    </header>

    <el-tabs v-model="activeTab" class="cs-kb-tabs">
      <!-- 文档管理 -->
      <el-tab-pane :label="`知识文档 (${documents.length})`" name="docs">
        <div class="cs-card-panel" v-loading="loadingDocs">
          <el-table :data="documents" row-key="id" empty-text="暂无知识文档，点击右上角上传 PDF/MD/TXT">
            <el-table-column label="文档标题" min-width="220">
              <template #default="{ row }">
                <div class="cs-doc-title-cell">
                  <Icon :name="docIcon(row.fileType)" :size="15" />
                  <span class="cs-doc-title">{{ row.title }}</span>
                </div>
              </template>
            </el-table-column>

            <el-table-column label="格式" width="110">
              <template #default="{ row }">
                <span class="cs-mono-tag">{{ row.fileType }}</span>
              </template>
            </el-table-column>

            <el-table-column label="向量化状态" width="150">
              <template #default="{ row }">
                <span class="cs-index-badge" :class="`is-${row.indexingStatus.toLowerCase()}`">
                  <span v-if="row.indexingStatus === 'PENDING' || row.indexingStatus === 'INDEXING'" class="cs-pulse-dot" />
                  <span>{{ indexingText(row.indexingStatus) }}</span>
                </span>
              </template>
            </el-table-column>

            <el-table-column label="切片数" width="90" align="center">
              <template #default="{ row }">
                <span class="cs-mono-num">{{ row.chunkCount }}</span>
              </template>
            </el-table-column>

            <el-table-column label="参与检索" width="100" align="center">
              <template #default="{ row }">
                <el-switch
                  :model-value="row.enabled"
                  :disabled="row.indexingStatus !== 'READY'"
                  @change="(val: string | number | boolean) => handleToggleDoc(row, Boolean(val))"
                />
              </template>
            </el-table-column>

            <el-table-column label="更新时间" width="170">
              <template #default="{ row }">
                <span class="cs-time-text">{{ formatDateTime(row.updatedAt) }}</span>
              </template>
            </el-table-column>

            <el-table-column label="操作" width="170" fixed="right">
              <template #default="{ row }">
                <el-button
                  link
                  type="primary"
                  :disabled="row.indexingStatus !== 'READY'"
                  @click="openChunksDrawer(row)"
                >
                  查看切片
                </el-button>
                <el-button link type="danger" @click="handleDeleteDoc(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>

      <!-- FAQ 管理 -->
      <el-tab-pane :label="`标准 FAQ (${faqs.length})`" name="faqs">
        <div class="cs-card-panel" v-loading="loadingFaqs">
          <el-table :data="faqs" row-key="id" empty-text="暂无标准 FAQ">
            <el-table-column label="标准问题" prop="question" min-width="220" />
            <el-table-column label="标准答复" min-width="280">
              <template #default="{ row }">
                <span class="cs-faq-answer">{{ row.answer }}</span>
              </template>
            </el-table-column>
            <el-table-column label="命中次数" width="95" align="center">
              <template #default="{ row }">
                <span class="cs-mono-num">{{ row.hitCount }}</span>
              </template>
            </el-table-column>
            <el-table-column label="启用" width="85" align="center">
              <template #default="{ row }">
                <el-switch
                  :model-value="row.enabled"
                  @change="(val: string | number | boolean) => handleToggleFaq(row, Boolean(val))"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="130" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" @click="openEditFaq(row)">编辑</el-button>
                <el-button link type="danger" @click="handleDeleteFaq(row)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </el-tab-pane>
    </el-tabs>

    <!-- 切片明细抽屉（父子分段白盒展示） -->
    <el-drawer v-model="chunksDrawerVisible" :title="`切片白盒查看：${activeDocTitle}`" size="540px">
      <div v-loading="loadingChunks" class="cs-chunks-list">
        <div v-if="!loadingChunks && chunks.length === 0" class="cs-chunks-empty">该文档暂无可用切片。</div>
        <article v-for="chunk in chunks" :key="chunk.id" class="cs-chunk-card">
          <div class="cs-chunk-head">
            <span class="cs-level-pill" :class="chunk.chunkLevel === 'PARENT' ? 'is-parent' : 'is-child'">
              {{ chunk.chunkLevel === 'PARENT' ? '父段 PARENT' : '子段 CHILD' }}
            </span>
            <span class="cs-chunk-locator">{{ chunk.locator }}</span>
            <span class="cs-chunk-hits">命中 {{ chunk.hitCount }} 次</span>
          </div>
          <p class="cs-chunk-body">{{ chunk.content }}</p>
        </article>
      </div>
    </el-drawer>

    <!-- 新增 / 编辑 FAQ 弹窗 -->
    <el-dialog
      v-model="faqDialogVisible"
      :title="editingFaqId ? '编辑标准 FAQ' : '新增标准 FAQ'"
      width="520px"
      destroy-on-close
    >
      <el-form label-position="top">
        <el-form-item label="标准问法" :error="faqErrors.question" required>
          <el-input v-model="faqForm.question" maxlength="120" show-word-limit placeholder="例如：会议现场是否有免费 Wi-Fi？" />
        </el-form-item>
        <el-form-item label="标准答复" :error="faqErrors.answer" required>
          <el-input
            v-model="faqForm.answer"
            type="textarea"
            :rows="5"
            maxlength="2000"
            show-word-limit
            placeholder="输入官方标准答复，启用后将作为高优先级知识参与检索"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="faqDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="savingFaq" @click="handleSaveFaq">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'
import type { IconName } from '@/components/ui/icons'
import {
  createAdminCsFaq,
  deleteAdminCsDocument,
  deleteAdminCsFaq,
  formatCsError,
  listAdminCsDocumentChunks,
  listAdminCsDocuments,
  listAdminCsFaqs,
  toggleAdminCsDocument,
  updateAdminCsFaq,
  uploadAdminCsDocument,
} from '@/features/cs/api'
import type {
  CsDocumentFileType,
  CsFaqItem,
  CsIndexingStatus,
  CsKnowledgeChunk,
  CsKnowledgeDocument,
} from '@/features/cs/types'
import { ApiError } from '@/http'
import { formatDateTime } from '@/utils/date'

const activeTab = ref<'docs' | 'faqs'>('docs')
const fileInputRef = ref<HTMLInputElement | null>(null)
const loadingDocs = ref(false)
const loadingFaqs = ref(false)
const uploading = ref(false)

const documents = ref<CsKnowledgeDocument[]>([])
const faqs = ref<CsFaqItem[]>([])

const chunksDrawerVisible = ref(false)
const loadingChunks = ref(false)
const activeDocTitle = ref('')
const chunks = ref<CsKnowledgeChunk[]>([])

const faqDialogVisible = ref(false)
const editingFaqId = ref<string | null>(null)
const savingFaq = ref(false)
const faqForm = reactive({ question: '', answer: '' })
const faqErrors = reactive<{ question: string; answer: string }>({ question: '', answer: '' })

let pollTimer: number | null = null

/** 停止文档异步入库轮询定时器。 */
function stopPolling(): void {
  if (pollTimer !== null) {
    window.clearTimeout(pollTimer)
    pollTimer = null
  }
}

/** 若存在 PENDING 或 INDEXING 文档，自动定时刷新状态直至全部终态。 */
function schedulePollIfNeeded(): void {
  stopPolling()
  const hasPending = documents.value.some(
    (doc) => doc.indexingStatus === 'PENDING' || doc.indexingStatus === 'INDEXING',
  )
  if (!hasPending) return

  pollTimer = window.setTimeout(() => {
    void loadDocuments(true)
  }, 1500)
}
// 仅在存在入库中文档时启动短轮询，终态后自动停表，避免后台常驻无效请求。

/** 加载知识库文档列表。 */
async function loadDocuments(silent = false): Promise<void> {
  if (!silent) loadingDocs.value = true
  try {
    documents.value = await listAdminCsDocuments()
    schedulePollIfNeeded()
  } catch (error) {
    if (!silent) ElMessage.error(formatCsError(error, '加载文档列表失败'))
  } finally {
    if (!silent) loadingDocs.value = false
  }
}

/** 加载标准 FAQ 列表。 */
async function loadFaqs(): Promise<void> {
  loadingFaqs.value = true
  try {
    faqs.value = await listAdminCsFaqs()
  } catch (error) {
    ElMessage.error(formatCsError(error, '加载 FAQ 列表失败'))
  } finally {
    loadingFaqs.value = false
  }
}

/** 刷新文档和 FAQ 两张表。 */
async function refreshAll(): Promise<void> {
  await Promise.all([loadDocuments(), loadFaqs()])
}

function triggerFilePicker(): void {
  fileInputRef.value?.click()
}

/** 处理文件选择并上传（返回 202 异步入库，随即自动轮询进度）。 */
async function handleFilePicked(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return

  uploading.value = true
  try {
    const created = await uploadAdminCsDocument(file)
    ElMessage.success(`已提交「${created.title}」，正在异步切片向量化...`)
    await loadDocuments()
  } catch (error) {
    ElMessage.error(formatCsError(error, '上传知识文档失败'))
  } finally {
    uploading.value = false
  }
}

/** 切换文档是否参与检索。 */
async function handleToggleDoc(doc: CsKnowledgeDocument, enabled: boolean): Promise<void> {
  try {
    const updated = await toggleAdminCsDocument(doc.id, enabled)
    doc.enabled = updated.enabled
    ElMessage.success(enabled ? '已启用该文档参与检索' : '已下架该文档')
  } catch (error) {
    ElMessage.error(formatCsError(error, '更新文档状态失败'))
  }
}

/** 删除文档及其全部切片。 */
async function handleDeleteDoc(doc: CsKnowledgeDocument): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除「${doc.title}」及其全部向量切片？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }

  try {
    await deleteAdminCsDocument(doc.id)
    documents.value = documents.value.filter((item) => item.id !== doc.id)
    ElMessage.success('文档已删除')
  } catch (error) {
    ElMessage.error(formatCsError(error, '删除文档失败'))
  }
}

/** 打开切片白盒抽屉。 */
async function openChunksDrawer(doc: CsKnowledgeDocument): Promise<void> {
  activeDocTitle.value = doc.title
  chunksDrawerVisible.value = true
  loadingChunks.value = true
  chunks.value = []
  try {
    chunks.value = await listAdminCsDocumentChunks(doc.id)
  } catch (error) {
    ElMessage.error(formatCsError(error, '加载切片失败'))
  } finally {
    loadingChunks.value = false
  }
}

function openCreateFaq(): void {
  editingFaqId.value = null
  faqForm.question = ''
  faqForm.answer = ''
  faqErrors.question = ''
  faqErrors.answer = ''
  faqDialogVisible.value = true
}

function openEditFaq(item: CsFaqItem): void {
  editingFaqId.value = item.id
  faqForm.question = item.question
  faqForm.answer = item.answer
  faqErrors.question = ''
  faqErrors.answer = ''
  faqDialogVisible.value = true
}

/** 保存新增或编辑的 FAQ，回填字段级校验错误。 */
async function handleSaveFaq(): Promise<void> {
  faqErrors.question = ''
  faqErrors.answer = ''
  savingFaq.value = true
  try {
    if (editingFaqId.value) {
      await updateAdminCsFaq(editingFaqId.value, {
        question: faqForm.question.trim(),
        answer: faqForm.answer.trim(),
      })
      ElMessage.success('FAQ 已更新')
    } else {
      await createAdminCsFaq({
        question: faqForm.question.trim(),
        answer: faqForm.answer.trim(),
      })
      ElMessage.success('FAQ 已新增并即时生效')
    }
    faqDialogVisible.value = false
    await loadFaqs()
  } catch (error) {
    if (error instanceof ApiError && error.errors) {
      faqErrors.question = error.errors.question ?? ''
      faqErrors.answer = error.errors.answer ?? ''
    }
    ElMessage.error(formatCsError(error, '保存 FAQ 失败'))
  } finally {
    savingFaq.value = false
  }
}

async function handleToggleFaq(item: CsFaqItem, enabled: boolean): Promise<void> {
  try {
    const updated = await updateAdminCsFaq(item.id, { enabled })
    item.enabled = updated.enabled
  } catch (error) {
    ElMessage.error(formatCsError(error, '切换 FAQ 状态失败'))
  }
}

async function handleDeleteFaq(item: CsFaqItem): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除 FAQ「${item.question}」？`, '删除确认', {
      type: 'warning',
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }

  try {
    await deleteAdminCsFaq(item.id)
    faqs.value = faqs.value.filter((entry) => entry.id !== item.id)
    ElMessage.success('FAQ 已删除')
  } catch (error) {
    ElMessage.error(formatCsError(error, '删除 FAQ 失败'))
  }
}

function docIcon(type: CsDocumentFileType): IconName {
  if (type === 'PDF') return 'file-text'
  if (type === 'MARKDOWN') return 'book-open'
  return 'list'
}

function indexingText(status: CsIndexingStatus): string {
  switch (status) {
    case 'PENDING':
      return '排队解析'
    case 'INDEXING':
      return '切片向量化中'
    case 'READY':
      return '已就绪'
    case 'FAILED':
      return '解析失败'
  }
}

onMounted(() => {
  void refreshAll()
})

onBeforeUnmount(() => {
  stopPolling()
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

.cs-admin-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.cs-hidden-input {
  display: none;
}

.cs-btn-gap {
  margin-left: 5px;
}

.cs-card-panel {
  background: var(--ss-bg);
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-lg);
  padding: 12px;
}

.cs-doc-title-cell {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--ss-ink);
  font-weight: 500;
}

.cs-mono-tag {
  font-family: var(--ss-font-mono);
  font-size: 11px;
  padding: 2px 7px;
  border-radius: var(--ss-r-badge);
  background: var(--ss-fill);
  color: var(--ss-ink-2);
}

.cs-mono-num {
  font-family: var(--ss-font-mono);
  font-size: 13px;
  color: var(--ss-ink);
}

.cs-time-text {
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-index-badge {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  font-weight: 600;
  padding: 2px 9px;
  border-radius: var(--ss-r-badge);
}

.cs-index-badge.is-ready {
  background: color-mix(in srgb, var(--ss-success) 12%, var(--ss-bg));
  color: var(--ss-success);
}

.cs-index-badge.is-pending,
.cs-index-badge.is-indexing {
  background: color-mix(in srgb, var(--ss-warning) 14%, var(--ss-bg));
  color: var(--ss-warning);
}

.cs-index-badge.is-failed {
  background: color-mix(in srgb, var(--ss-danger) 12%, var(--ss-bg));
  color: var(--ss-danger);
}

.cs-pulse-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--ss-warning);
  animation: csPulse 1.1s ease-in-out infinite;
}

@keyframes csPulse {
  0%,
  100% {
    opacity: 0.35;
  }
  50% {
    opacity: 1;
  }
}

.cs-faq-answer {
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  font-size: 13px;
  color: var(--ss-ink-2);
}

.cs-chunks-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.cs-chunks-empty {
  text-align: center;
  color: var(--ss-muted);
  padding: 36px 0;
  font-size: 13px;
}

.cs-chunk-card {
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-md);
  padding: 12px 14px;
  background: var(--ss-bg-soft);
}

.cs-chunk-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}

.cs-level-pill {
  font-family: var(--ss-font-mono);
  font-size: 11px;
  font-weight: 600;
  padding: 2px 7px;
  border-radius: var(--ss-r-badge);
}

.cs-level-pill.is-parent {
  background: var(--ss-navy);
  color: var(--ss-bg);
}

.cs-level-pill.is-child {
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
}

.cs-chunk-locator {
  font-size: 12px;
  font-weight: 600;
  color: var(--ss-ink);
}

.cs-chunk-hits {
  margin-left: auto;
  font-size: 12px;
  color: var(--ss-muted);
}

.cs-chunk-body {
  margin: 0;
  font-size: 13px;
  line-height: 1.65;
  color: var(--ss-ink-2);
  white-space: pre-wrap;
}
</style>
