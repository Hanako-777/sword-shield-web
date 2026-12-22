<template>
  <div class="preview-shell">
    <!-- 顶部原型控制台（含模拟门户头像菜单，独立于正式业务代码） -->
    <header class="preview-bar">
      <div class="preview-brand">
        <span class="preview-badge">CS PROTOTYPE</span>
        <strong class="preview-title">西湖论剑智能客服交互原型</strong>
      </div>

      <nav class="preview-mode-switch" aria-label="视角切换">
        <button
          type="button"
          class="preview-tab"
          :class="{ 'is-active': perspective === 'portal' }"
          @click="switchPerspective('portal')"
        >
          <Icon name="message-circle" :size="15" />
          <span>前台参会者视角</span>
          <span v-if="previewLoggedIn && unreadTicketCount > 0 && perspective === 'admin'" class="preview-tab-dot" />
        </button>
        <button
          type="button"
          class="preview-tab"
          :class="{ 'is-active': perspective === 'admin' }"
          @click="switchPerspective('admin')"
        >
          <Icon name="grid" :size="15" />
          <span>管理后台视角</span>
        </button>
      </nav>

      <div class="preview-tools">
        <!-- 模拟门户用户头像下拉菜单（我的工单入口 + 未读红点） -->
        <el-popover
          v-if="perspective === 'portal' && previewLoggedIn"
          v-model:visible="accountMenuOpen"
          placement="bottom-end"
          :width="210"
          trigger="click"
        >
          <template #reference>
            <button type="button" class="preview-avatar-btn" aria-label="账户菜单">
              <span class="preview-avatar-circle">张</span>
              <span class="preview-avatar-name">参会者张明</span>
              <span v-if="unreadTicketCount > 0" class="preview-avatar-dot" aria-label="有未读工单回复" />
              <Icon name="chevron-down" :size="14" />
            </button>
          </template>

          <div class="account-menu">
            <div class="account-menu-label">账户</div>
            <button type="button" class="account-menu-item" :class="{ 'is-active': portalPage === 'home' }" @click="goPortalPage('home')">
              <Icon name="home" :size="16" />
              <span>大会门户首页</span>
            </button>
            <button type="button" class="account-menu-item" @click="notifyMockAccountNav('个人信息')">
              <Icon name="user" :size="16" />
              <span>个人信息</span>
            </button>
            <button type="button" class="account-menu-item" @click="notifyMockAccountNav('我的订单')">
              <Icon name="shopping-cart" :size="16" />
              <span>我的订单</span>
            </button>
            <button
              type="button"
              class="account-menu-item"
              :class="{ 'is-active': portalPage === 'tickets' }"
              @click="openMyTicketsPage()"
            >
              <Icon name="ticket" :size="16" />
              <span>我的工单</span>
              <span v-if="unreadTicketCount > 0" class="account-unread-badge">{{ unreadTicketCount }}</span>
            </button>
          </div>
        </el-popover>

        <div class="preview-auth-toggle">
          <span class="preview-tool-label">登录态</span>
          <el-switch
            v-model="previewLoggedIn"
            active-text="已登录"
            inactive-text="未登录"
            inline-prompt
          />
        </div>

        <button type="button" class="preview-reset-btn" :disabled="resetting" @click="handleResetData">
          <Icon name="refresh-cw" :size="13" />
          <span>{{ resetting ? '重置中...' : '重置数据' }}</span>
        </button>
      </div>
    </header>

    <!-- 视角一：前台参会者（支持「门户首页」与从头像菜单进入的「我的工单」独立页） -->
    <main v-show="perspective === 'portal'" class="preview-portal-stage">
      <!-- 页面 A：模拟门户首页 + 6 条测试剧本指引 -->
      <div v-if="portalPage === 'home'" class="portal-hero-card">
        <div class="portal-hero-eyebrow">2026 西湖论剑 · 数字安全大会门户（原型预览背景）</div>
        <h1 class="portal-hero-title">拖动或点击右下角机器人，体验大会助手与工单闭环</h1>
        <p class="portal-hero-desc">
          所有对话、白盒引用、转人工工单与后台回复均走真实 HTTP / SSE 请求到本地 Mock 中间件。点击顶部右侧「参会者张明」头像即可进入「我的工单」独立页面。
        </p>

        <div class="scenario-grid">
          <article v-for="item in scenarios" :key="item.id" class="scenario-card">
            <div class="scenario-head">
              <span class="scenario-num">{{ item.code }}</span>
              <strong>{{ item.title }}</strong>
            </div>
            <p class="scenario-desc">{{ item.desc }}</p>
            <div class="scenario-prompt">试试问：「{{ item.sample }}」</div>
          </article>
        </div>

        <div class="portal-tip-strip">
          <Icon name="bell" :size="15" />
          <span>
            完整工单闭环：右下角发起转人工并提交工单（原对话自动锁定）→ 顶部切到「管理后台视角」回复 → 切回「前台参会者视角」观察右上角头像亮红点 → 点头像进「我的工单」！
          </span>
        </div>
      </div>

      <!-- 页面 B：独立全宽「我的工单」页面（从头像下拉菜单或已锁对话进入） -->
      <div v-else class="portal-tickets-wrap">
        <div class="portal-breadcrumb">
          <button type="button" class="breadcrumb-back" @click="goPortalPage('home')">
            <Icon name="arrow-left" :size="14" />
            <span>返回大会门户</span>
          </button>
          <span class="breadcrumb-sep">/</span>
          <span>账户</span>
          <span class="breadcrumb-sep">/</span>
          <strong>我的工单</strong>
        </div>

        <div v-if="!previewLoggedIn" class="portal-login-tip">
          <Icon name="lock" :size="24" />
          <p>请先登录后查看您的个人工单记录</p>
          <el-button type="primary" @click="handleLoginRequired">一键切换为演示登录态</el-button>
        </div>

        <CsMyTicketsPage
          v-else
          ref="myTicketsPageRef"
          :request-auth="previewAuth"
          :initial-ticket-id="focusedTicketId"
          @unread-change="(count) => (unreadTicketCount = count)"
        />
      </div>

      <!-- 全局可拖动 AI 机器人悬浮窗 -->
      <CsAssistantWidget
        ref="widgetRef"
        :logged-in="previewLoggedIn"
        :request-auth="previewAuth"
        :default-open="true"
        @navigate="handlePreviewNavigate"
        @login-required="handleLoginRequired"
        @open-ticket="openMyTicketsPage"
        @ticket-created="handleTicketCreated"
      />
    </main>

    <!-- 视角二：管理后台客服模块（工单处理台 / 知识库管理 / 客服洞察） -->
    <main v-if="perspective === 'admin'" class="preview-admin-stage">
      <aside class="admin-sidebar">
        <div class="admin-sidebar-title">智能客服管理</div>
        <button
          type="button"
          class="admin-nav-item"
          :class="{ 'is-active': adminTab === 'tickets' }"
          @click="adminTab = 'tickets'"
        >
          <Icon name="ticket" :size="16" />
          <span>客服工单处理台</span>
        </button>
        <button
          type="button"
          class="admin-nav-item"
          :class="{ 'is-active': adminTab === 'knowledge' }"
          @click="adminTab = 'knowledge'"
        >
          <Icon name="book-open" :size="16" />
          <span>知识库与 FAQ 管理</span>
        </button>
        <button
          type="button"
          class="admin-nav-item"
          :class="{ 'is-active': adminTab === 'insights' }"
          @click="adminTab = 'insights'"
        >
          <Icon name="bar-chart" :size="16" />
          <span>客服洞察与闭环</span>
        </button>
      </aside>

      <div class="admin-content">
        <AdminCsTickets
          v-if="adminTab === 'tickets'"
          ref="adminTicketsRef"
          @ticket-updated="handleAdminTicketUpdated"
        />
        <AdminCsKnowledge v-else-if="adminTab === 'knowledge'" ref="adminKnowledgeRef" />
        <AdminCsInsights v-else ref="adminInsightsRef" />
      </div>
    </main>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'
import AdminCsInsights from '@/features/cs/admin/AdminCsInsights.vue'
import AdminCsKnowledge from '@/features/cs/admin/AdminCsKnowledge.vue'
import AdminCsTickets from '@/features/cs/admin/AdminCsTickets.vue'
import { getMyCsTicketUnreadCount } from '@/features/cs/api'
import CsMyTicketsPage from '@/features/cs/pages/CsMyTicketsPage.vue'
import type { CsActionCard, CsRequestAuth, CsTicketSummary } from '@/features/cs/types'
import CsAssistantWidget from '@/features/cs/widget/CsAssistantWidget.vue'

interface ScenarioGuide {
  id: string
  code: string
  title: string
  desc: string
  sample: string
}

const scenarios: ScenarioGuide[] = [
  {
    id: 's1',
    code: '剧本 01',
    title: 'Markdown 规则问答 + 白盒引用',
    desc: '验证流式输出、参考来源胶囊，以及点击滑出原文定位抽屉与点赞/点踩图标。',
    sample: 'VIP 票能退吗？发票怎么开？',
  },
  {
    id: 's2',
    code: '剧本 02',
    title: 'PDF 页码级引用 + 临时预览链接',
    desc: '点击 PDF 引用胶囊后，在抽屉中动态调用 /preview-url 跳转到指定页码。',
    sample: '白皮书里关于数据入表有什么建议？',
  },
  {
    id: 's3',
    code: '剧本 03',
    title: '实时工具查询 + 业务跳转卡片',
    desc: '验证「正在查询活动/订单…」状态条，以及由前端 routeResolver 映射的动作卡片。',
    sample: '明天还有哪些活动？ / 查一下我的订单',
  },
  {
    id: 's4',
    code: '剧本 04',
    title: '转人工锁会话 + 头像红点工单闭环',
    desc: '提单后原对话自动锁定只读 → 后台回复 → 头像亮红点 → 点头像进「我的工单」。',
    sample: '我付完钱订单没更新，转人工',
  },
  {
    id: 's5',
    code: '剧本 05',
    title: '越界护栏拒答 + 未登录门禁',
    desc: '切换顶栏「未登录」验证登录门禁；提问天气等无关话题验证拒答与点踩反馈。',
    sample: '杭州明天天气怎么样？',
  },
  {
    id: 's6',
    code: '剧本 06',
    title: '后台异步入库 + 知识飞轮沉淀',
    desc: '在后台上传文档观察 PENDING → INDEXING → READY，并将拒答/工单一键沉淀为 FAQ。',
    sample: '切到「管理后台视角」操作',
  },
]

const perspective = ref<'portal' | 'admin'>('portal')
const portalPage = ref<'home' | 'tickets'>('home')
const adminTab = ref<'tickets' | 'knowledge' | 'insights'>('tickets')
const previewLoggedIn = ref(true)
const accountMenuOpen = ref(false)
const unreadTicketCount = ref(0)
const focusedTicketId = ref<string | null>(null)
const resetting = ref(false)

const widgetRef = ref<InstanceType<typeof CsAssistantWidget> | null>(null)
const myTicketsPageRef = ref<InstanceType<typeof CsMyTicketsPage> | null>(null)
const adminTicketsRef = ref<InstanceType<typeof AdminCsTickets> | null>(null)
const adminKnowledgeRef = ref<InstanceType<typeof AdminCsKnowledge> | null>(null)
const adminInsightsRef = ref<InstanceType<typeof AdminCsInsights> | null>(null)

/** 通过外部注入鉴权覆盖，让顶部开关直接控制所有 C 端接口的真实 Bearer Token。 */
const previewAuth = computed<CsRequestAuth>(() => ({
  getAccessToken: () => (previewLoggedIn.value ? 'preview-demo-user-token' : null),
}))

/** 刷新右上角头像下拉菜单上的未读工单红点数。 */
async function refreshTicketUnread(): Promise<void> {
  if (!previewLoggedIn.value) {
    unreadTicketCount.value = 0
    return
  }
  try {
    const res = await getMyCsTicketUnreadCount(previewAuth.value)
    unreadTicketCount.value = res.unreadCount
  } catch {
    // 静默忽略角标刷新失败。
  }
}

/** 切换前后台视角；切回前台时刷新红点与工单页数据。 */
function switchPerspective(next: 'portal' | 'admin'): void {
  perspective.value = next
  accountMenuOpen.value = false
  if (next === 'portal') {
    void refreshTicketUnread()
    if (portalPage.value === 'tickets') {
      void nextTick(() => myTicketsPageRef.value?.refresh())
    }
  }
}

function goPortalPage(page: 'home' | 'tickets'): void {
  accountMenuOpen.value = false
  portalPage.value = page
}

/** 从头像下拉菜单或已锁定的 AI 对话进入「我的工单」独立页。 */
function openMyTicketsPage(ticketId?: string): void {
  accountMenuOpen.value = false
  perspective.value = 'portal'
  portalPage.value = 'tickets'
  focusedTicketId.value = ticketId ?? null
  void nextTick(() => {
    void myTicketsPageRef.value?.refresh(focusedTicketId.value)
  })
}

function notifyMockAccountNav(label: string): void {
  accountMenuOpen.value = false
  ElMessage.info(`【原型导航】正式站点中点击此处进入「${label}」页面`)
}

/** 预览模式下拦截业务动作卡片跳转，弹出将要跳转的真实站内路由。 */
function handlePreviewNavigate(path: string, card: CsActionCard): void {
  ElMessage.info(`【预览跳转】正式环境将通过 router.push 前往 ${path}（${card.title}）`)
}

/** 未登录时快捷切换为已登录演示态。 */
function handleLoginRequired(): void {
  previewLoggedIn.value = true
  ElMessage.success('已切换为「参会者张明」演示登录态')
}

function handleTicketCreated(ticket: CsTicketSummary): void {
  ElMessage.success(`工单 ${ticket.ticketNo} 已提交，当前对话已锁定，可从头像菜单进入「我的工单」跟进`)
  void refreshTicketUnread()
  if (portalPage.value === 'tickets') {
    void myTicketsPageRef.value?.refresh(ticket.id)
  }
}

function handleAdminTicketUpdated(): void {
  void refreshTicketUnread()
}

/** 重置本地 Vite Mock 内存数据到初始演示剧本。 */
async function handleResetData(): Promise<void> {
  resetting.value = true
  try {
    const response = await fetch('/api/cs/preview/reset', { method: 'POST' })
    if (!response.ok) {
      throw new Error(`HTTP ${response.status}`)
    }
    ElMessage.success('演示数据已重置为初始状态')
    focusedTicketId.value = null
    await widgetRef.value?.reloadAll()
    await refreshTicketUnread()
    await myTicketsPageRef.value?.refresh()
    await adminTicketsRef.value?.refresh()
    await adminKnowledgeRef.value?.refresh()
    await adminInsightsRef.value?.refresh()
  } catch (error) {
    ElMessage.error(error instanceof Error ? `重置失败：${error.message}` : '重置演示数据失败')
  } finally {
    resetting.value = false
  }
}

watch(previewLoggedIn, (logged) => {
  if (logged) {
    void refreshTicketUnread()
  } else {
    unreadTicketCount.value = 0
    accountMenuOpen.value = false
  }
})

onMounted(() => {
  void refreshTicketUnread()
})
</script>

<style scoped>
.preview-shell {
  min-height: 100vh;
  background: var(--ss-bg-soft);
  color: var(--ss-ink);
  display: flex;
  flex-direction: column;
}

.preview-bar {
  position: sticky;
  top: 0;
  z-index: 1000;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  padding: 10px 22px;
  background: var(--ss-navy);
  color: var(--ss-bg);
  border-bottom: 1px solid color-mix(in srgb, var(--ss-bg) 14%, var(--ss-navy));
}

.preview-brand {
  display: flex;
  align-items: center;
  gap: 10px;
}

.preview-badge {
  font-family: var(--ss-font-mono);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.06em;
  padding: 2px 8px;
  border-radius: var(--ss-r-badge);
  background: var(--ss-teal);
  color: var(--ss-navy);
}

.preview-title {
  font-size: 15px;
  font-weight: 600;
}

.preview-mode-switch {
  display: inline-flex;
  padding: 3px;
  border-radius: var(--ss-r-pill);
  background: color-mix(in srgb, var(--ss-bg) 12%, var(--ss-navy));
  gap: 4px;
}

.preview-tab {
  position: relative;
  border: none;
  background: transparent;
  color: color-mix(in srgb, var(--ss-bg) 80%, var(--ss-navy));
  padding: 6px 14px;
  border-radius: var(--ss-r-pill);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  transition: all var(--ss-dur) var(--ss-ease);
}

.preview-tab:hover {
  color: var(--ss-bg);
}

.preview-tab.is-active {
  background: var(--ss-bg);
  color: var(--ss-navy);
  font-weight: 600;
}

.preview-tab-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--ss-danger);
}

.preview-tools {
  display: flex;
  align-items: center;
  gap: 12px;
}

.preview-avatar-btn {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 4px 10px 4px 5px;
  border: 1px solid color-mix(in srgb, var(--ss-bg) 22%, var(--ss-navy));
  border-radius: var(--ss-r-pill);
  background: color-mix(in srgb, var(--ss-bg) 10%, var(--ss-navy));
  color: var(--ss-bg);
  font-size: 13px;
  cursor: pointer;
  transition: background-color var(--ss-dur) var(--ss-ease);
}

.preview-avatar-btn:hover {
  background: color-mix(in srgb, var(--ss-bg) 18%, var(--ss-navy));
}

.preview-avatar-circle {
  display: grid;
  place-items: center;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  background: var(--ss-teal);
  color: var(--ss-navy);
  font-size: 12px;
  font-weight: 700;
}

.preview-avatar-name {
  font-weight: 500;
}

.preview-avatar-dot {
  position: absolute;
  top: -2px;
  right: -2px;
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: var(--ss-danger);
  box-shadow: 0 0 0 2px var(--ss-navy);
}

.account-menu {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.account-menu-label {
  padding: 2px 8px 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--ss-muted);
}

.account-menu-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 8px 10px;
  border: 0;
  border-radius: var(--ss-r-sm);
  background: transparent;
  color: var(--ss-ink-2);
  font-size: 13px;
  text-align: left;
  cursor: pointer;
  transition: background-color var(--ss-dur) var(--ss-ease);
}

.account-menu-item:hover {
  background: var(--ss-fill);
  color: var(--ss-ink);
}

.account-menu-item.is-active {
  background: var(--ss-teal-soft);
  color: var(--ss-navy);
  font-weight: 600;
}

.account-unread-badge {
  margin-left: auto;
  min-width: 18px;
  height: 18px;
  padding: 0 6px;
  border-radius: var(--ss-r-pill);
  background: var(--ss-danger);
  color: var(--ss-bg);
  font-size: 11px;
  font-weight: 700;
  display: grid;
  place-items: center;
}

.preview-auth-toggle {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.preview-tool-label {
  font-size: 12px;
  color: color-mix(in srgb, var(--ss-bg) 82%, var(--ss-navy));
}

.preview-reset-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 30px;
  padding: 0 11px;
  border: 1px solid color-mix(in srgb, var(--ss-bg) 28%, var(--ss-navy));
  border-radius: var(--ss-r-btn-sm);
  background: color-mix(in srgb, var(--ss-bg) 10%, var(--ss-navy));
  color: var(--ss-bg);
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color var(--ss-dur) var(--ss-ease);
}

.preview-reset-btn:hover:not(:disabled) {
  background: color-mix(in srgb, var(--ss-bg) 20%, var(--ss-navy));
}

.preview-reset-btn:disabled {
  opacity: 0.6;
  cursor: wait;
}

.preview-portal-stage {
  flex: 1;
  padding: 24px 24px 96px;
  max-width: 1160px;
  width: 100%;
  margin: 0 auto;
}

.portal-hero-card {
  background: var(--ss-bg);
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-xl);
  padding: 28px;
  display: flex;
  flex-direction: column;
  gap: 18px;
  max-width: 720px;
}

.portal-hero-eyebrow {
  font-size: 12px;
  font-weight: 600;
  color: var(--ss-teal-ink);
  letter-spacing: 0.04em;
}

.portal-hero-title {
  margin: 0;
  font-size: 23px;
  line-height: 1.3;
  color: var(--ss-ink);
}

.portal-hero-desc {
  margin: 0;
  font-size: 14px;
  line-height: 1.65;
  color: var(--ss-muted);
}

.scenario-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}

.scenario-card {
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-md);
  padding: 12px 14px;
  background: var(--ss-bg-soft);
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.scenario-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--ss-ink);
}

.scenario-num {
  font-family: var(--ss-font-mono);
  font-size: 11px;
  font-weight: 700;
  padding: 1px 6px;
  border-radius: var(--ss-r-badge);
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
}

.scenario-desc {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--ss-muted);
}

.scenario-prompt {
  font-size: 12px;
  font-weight: 600;
  color: var(--ss-navy);
}

.portal-tip-strip {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  border-radius: var(--ss-r-md);
  background: var(--ss-teal-soft);
  color: var(--ss-teal-ink);
  font-size: 13px;
  line-height: 1.5;
}

.portal-tickets-wrap {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.portal-breadcrumb {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--ss-muted);
}

.breadcrumb-back {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  border: 0;
  background: transparent;
  padding: 0;
  color: var(--ss-navy);
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}

.breadcrumb-back:hover {
  text-decoration: underline;
}

.breadcrumb-sep {
  color: var(--ss-subtle);
}

.portal-login-tip {
  background: var(--ss-bg);
  border: 1px solid var(--ss-line);
  border-radius: var(--ss-r-lg);
  padding: 48px 24px;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 12px;
  color: var(--ss-muted);
}

.preview-admin-stage {
  flex: 1;
  display: grid;
  grid-template-columns: 224px minmax(0, 1fr);
  min-height: calc(100vh - 58px);
}

.admin-sidebar {
  background: var(--ss-bg);
  border-right: 1px solid var(--ss-line);
  padding: 18px 12px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.admin-sidebar-title {
  padding: 4px 10px 10px;
  font-size: 12px;
  font-weight: 700;
  color: var(--ss-muted);
  letter-spacing: 0.04em;
}

.admin-nav-item {
  border: none;
  background: transparent;
  color: var(--ss-ink-2);
  padding: 10px 12px;
  border-radius: var(--ss-r-md);
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
  display: flex;
  align-items: center;
  gap: 9px;
  text-align: left;
  transition: background var(--ss-dur) var(--ss-ease);
}

.admin-nav-item:hover {
  background: var(--ss-fill);
}

.admin-nav-item.is-active {
  background: var(--ss-teal-soft);
  color: var(--ss-navy);
  font-weight: 600;
}

.admin-content {
  padding: 22px 26px;
  min-width: 0;
}

@media (max-width: 900px) {
  .scenario-grid {
    grid-template-columns: 1fr;
  }

  .preview-admin-stage {
    grid-template-columns: 1fr;
  }

  .admin-sidebar {
    flex-direction: row;
    border-right: none;
    border-bottom: 1px solid var(--ss-line);
    overflow-x: auto;
  }
}
</style>
