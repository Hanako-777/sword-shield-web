<template>
  <div class="auth-page admin-auth-page">
    <div class="auth-card admin-auth-card">
      <div class="auth-header">
        <div class="auth-top-row">
          <h1 class="auth-title">管理后台登录</h1>
          <router-link class="auth-switch" to="/login">返回前台 →</router-link>
        </div>
        <p class="auth-subtitle">仅限大会工作人员使用，用于管理活动、媒体与数据。</p>
      </div>
      <el-form :model="form" @submit.prevent="login" class="auth-form">
        <el-form-item>
          <el-input 
            v-model="form.username" 
            placeholder="管理员用户名"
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
            placeholder="管理员密码"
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
            class="auth-button admin-auth-button"
          >
            登录后台
          </el-button>
        </el-form-item>
      </el-form>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 管理员登录页。
 *
 * - 登录后由 Identity 下发会话 Cookie，页面在内存中保存管理员信息和 CSRF token。
 * - 登录成功后根据 query `redirect` 跳转到后台目标页面（默认 `/admin/dashboard`）。
 *
 * 依赖接口：
 * - POST `/admin/auth/login`
 */
import { reactive, ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { adminErrorMessage, useAdminAuthStore } from './store'
import { adminRedirect } from './navigation'
import { ElMessage } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'

const auth = useAdminAuthStore()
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
    await auth.login(form)
    ElMessage.success('登录成功')
    await router.push(adminRedirect(router, route.query.redirect))
  } catch (error) {
    ElMessage.error(adminErrorMessage(error, '登录失败，请稍后重试'))
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.auth-page.admin-auth-page {
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px 16px;
  background: var(--ss-bg-soft);
}

.auth-card.admin-auth-card {
  width: 100%;
  max-width: 440px;
  padding: 32px 32px 28px;
  border-radius: 8px;
  background: var(--ss-bg);
  border: 1px solid var(--ss-line-strong);
  box-shadow: var(--ss-shadow-pop);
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
  color: var(--ss-muted);
  text-decoration: none;
  white-space: nowrap;
}

.auth-switch:hover {
  color: var(--ss-navy);
  text-decoration: underline;
}

.auth-title {
  font-size: 22px;
  font-weight: 700;
  color: var(--ss-navy);
}

.auth-subtitle {
  margin-top: 6px;
  font-size: 13px;
  color: var(--ss-muted);
}

.auth-form {
  margin-top: 8px;
}

.admin-auth-button {
  width: 100%;
  background: var(--ss-navy);
  border-color: var(--ss-navy);
  font-size: 15px;
  font-weight: 600;
}

.admin-auth-button:hover {
  background: var(--ss-navy-hover);
  border-color: var(--ss-navy-hover);
}
</style>
