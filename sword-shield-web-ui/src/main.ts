/**
 * 前端应用入口。
 *
 * - 初始化 Vue App
 * - 注册 Router 与全局未捕获异常兜底
 * - 引入并注册 Element Plus（图标统一使用本地 `<Icon>` 组件）
 */
import axios from 'axios'
import ElementPlus, { ElMessage } from 'element-plus'
import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import router from './router'
import '@fontsource-variable/inter'
import '@fontsource/noto-sans-sc/400.css'
import '@fontsource/noto-sans-sc/500.css'
import '@fontsource/noto-sans-sc/600.css'
import 'element-plus/dist/index.css'
// 设计规范与全局样式：必须在 Element Plus 样式之后引入，才能覆盖其主题变量
import './styles/tokens.css'
import './styles/base.css'

/** 上次展示全局兜底错误提示的时间戳，用于防止连续报错刷屏。 */
let lastGlobalErrorAt = 0

/**
 * 节流展示全局未捕获异常提示。
 *
 * @param message 展示给用户的安全通用文案
 */
function notifyGlobalError(message: string) {
  const now = Date.now()
  if (now - lastGlobalErrorAt < 3000) return
  lastGlobalErrorAt = now
  ElMessage.error(message)
}

const app = createApp(App)

// 1. 兜底 Vue 渲染与事件回调中的未捕获运行异常。
app.config.errorHandler = (error, _instance, info) => {
  console.error('[Vue Runtime Error]', info, error)
  notifyGlobalError('页面出现异常，请刷新后重试')
}

// 2. 兜底未被页面 try/catch 消费的异步 Promise 异常，跳过主动取消请求。
window.addEventListener('unhandledrejection', (event) => {
  if (axios.isCancel(event.reason)) return
  console.error('[Unhandled Rejection]', event.reason)
  notifyGlobalError('操作执行异常，请稍后重试')
})

app.use(createPinia())
app.use(router)
app.use(ElementPlus)
app.mount('#app')
