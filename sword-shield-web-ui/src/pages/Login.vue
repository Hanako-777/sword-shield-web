<template>
  <div class="auth-page">
    <div class="auth-card">
      <div class="auth-header">
        <div class="auth-top-row">
          <h1 class="auth-title">登录西湖论剑</h1>
          <router-link class="auth-switch" to="/admin/login">管理后台 →</router-link>
        </div>
        <p class="auth-subtitle">用于报名活动、下载资料和查看个人信息。</p>
      </div>
      <el-form :model="form" @submit.prevent="login" class="auth-form">
        <el-form-item>
          <el-input
            v-model="form.username"
            placeholder="请输入用户名"
            size="large"
          >
            <template #prefix>
              <Icon name="user" :size="16" />
            </template>
          </el-input>
        </el-form-item>
        <el-form-item>
          <el-input
            v-model="form.password"
            type="password"
            placeholder="请输入密码"
            size="large"
            show-password
          >
            <template #prefix>
              <Icon name="lock" :size="16" />
            </template>
          </el-input>
        </el-form-item>
        <el-form-item>
          <el-button
            type="primary"
            @click="login"
            :loading="loading"
            size="large"
            class="auth-button"
          >
            登录
          </el-button>
        </el-form-item>
        <div class="auth-footer">
          <span>还没有账号？</span>
          <el-button link @click="$router.push('/register')" type="primary">
            去注册
          </el-button>
        </div>
      </el-form>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 用户登录页。
 *
 * - 调用后端登录接口换取 JWT，并写入 localStorage：`token/userId/username/userAvatar`。
 * - 登录成功后根据 query `redirect` 跳回原页面。
 *
 * 依赖接口：
 * - POST `/user/auth/login`
 */
import { reactive, ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import api, { saveLogin } from '../api'
import type { components } from '../generated/openapi'
import { ElMessage } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'

const router = useRouter()
const route = useRoute()
const form = reactive({ username: '', password: '' })
const loading = ref(false)

async function login() {
  if (!form.username || !form.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  
  loading.value = true
  try {
    const { data } = await api.post<components['schemas']['LoginResponse']>('/user/auth/login', form)
    saveLogin(data)
    ElMessage.success('登录成功')
    router.push(resolveSafeRedirect(route.query.redirect))
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '请求失败，请稍后重试')
  } finally {
    loading.value = false
  }
}

/**
 * 校验登录后回跳地址，只允许跳转到已注册的前台站内页面。
 *
 * @param raw 路由 query 中的 redirect 参数
 * @returns 安全的站内路径，不合法时回退到首页 `'/'`
 */
function resolveSafeRedirect(raw: unknown): string {
  // 1. 仅接受单斜杠开头的站内相对路径，拦截外部域名或协议相对路径（如 //evil.com）。
  if (typeof raw !== 'string' || !raw.startsWith('/') || raw.startsWith('//')) {
    return '/'
  }

  // 2. 确认目标路径已注册且不属于登录、注册或管理后台，避免跳到空白页或错误端。
  const target = router.resolve(raw).matched.at(-1)
  if (
    !target
    || target.path === '/login'
    || target.path === '/register'
    || target.path === '/admin'
    || target.path.startsWith('/admin/')
  ) {
    return '/'
  }

  return raw
}
</script>

<style scoped>
.auth-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 16px;
  background: #f6f8fa;
}

.auth-card {
  width: 100%;
  max-width: 440px;
  padding: 32px 32px 28px;
  border-radius: 8px;
  background: #ffffff;
  border: 1px solid #d8e0e5;
  box-shadow: 0 4px 16px rgba(11, 37, 69, 0.06);
}

.auth-header {
  margin-bottom: 24px;
}

.auth-top-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
}

.auth-switch {
  font-size: 13px;
  color: #506273;
  text-decoration: none;
  white-space: nowrap;
}

.auth-switch:hover {
  color: #0b2545;
  text-decoration: underline;
}

.auth-title {
  font-size: 22px;
  font-weight: 700;
  color: #0b2545;
}

.auth-subtitle {
  margin-top: 6px;
  font-size: 13px;
  color: #506273;
}

.auth-form {
  margin-top: 8px;
}

.auth-button {
  width: 100%;
  background: #0b2545;
  border-color: #0b2545;
  font-size: 15px;
  font-weight: 600;
}

.auth-button:hover {
  background: #183a63;
  border-color: #183a63;
}

.auth-footer {
  text-align: center;
  margin-top: 8px;
  color: #506273;
  font-size: 13px;
}
</style>
