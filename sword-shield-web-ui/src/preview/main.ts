/**
 * 智能客服独立交互原型入口（仅由 `npm run dev:cs-preview` 加载，不影响正式主应用打包与路由）。
 */
import { createApp } from 'vue'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import '@fontsource-variable/inter'
import '@fontsource/noto-sans-sc/400.css'
import '@fontsource/noto-sans-sc/500.css'
import '@fontsource/noto-sans-sc/600.css'
import 'element-plus/dist/index.css'
import '@/styles/tokens.css'
import '@/styles/base.css'
import CsPreviewShell from '@/preview/CsPreviewShell.vue'

const app = createApp(CsPreviewShell)
app.use(ElementPlus, { locale: zhCn })
app.mount('#app')
