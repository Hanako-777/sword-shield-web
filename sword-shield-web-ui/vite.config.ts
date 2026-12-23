/**
 * Vite 配置（开发/构建）。
 *
 * - 本地开发端口：5173
 * - 代理 `/api` → `http://localhost:8080`（对接后端网关/聚合服务）
 */
import { fileURLToPath, URL } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import { csMockPlugin } from './preview-mock/csMockPlugin'

export default defineConfig(({ mode }) => {
  const resolve = {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  }

  // 独立智能客服原型预览模式：启用本地 HTTP/SSE Mock，不改动主站路由与后端代理。
  if (mode === 'cs-preview') {
    return {
      plugins: [vue(), csMockPlugin()],
      resolve,
      server: {
        port: 5175,
        strictPort: true,
      },
    }
  }

  return {
    plugins: [vue()],
    resolve,
    server: {
      port: 5173,
      proxy: {
        '/api': {
          target: 'http://localhost:8080',
          changeOrigin: true,
          secure: false,
          configure(proxy) {
            // 开发入口覆盖客户端传入的 X-Forwarded-For，和 Nginx 策略一致。
            proxy.on('proxyReq', (proxyReq, req) => {
              if (req.socket.remoteAddress) {
                proxyReq.setHeader('X-Forwarded-For', req.socket.remoteAddress)
              }
            })
          },
        },
      },
    },
  }
})
