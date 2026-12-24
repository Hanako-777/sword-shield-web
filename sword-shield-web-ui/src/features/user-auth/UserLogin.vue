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
        <el-form-item :error="fieldErrors.username">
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
        <el-form-item :error="fieldErrors.password">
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
            native-type="submit"
            :loading="loading"
            size="large"
            class="auth-button"
          >
            登录
          </el-button>
        </el-form-item>
        <div class="auth-footer">
          <span>还没有账号？</span>
          <el-button link @click="router.push({ path: '/register', query: { redirect: route.query.redirect } })" type="primary">
            去注册
          </el-button>
        </div>
      </el-form>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import Icon from '@/components/ui/Icon.vue'
import { ApiError } from '@/http'
import { userAuthErrorMessage, userRedirect } from './navigation'
import { useUserAuthStore } from './store'

const router = useRouter()
const route = useRoute()
const auth = useUserAuthStore()
const fieldErrors = ref<Record<string, string>>({})
const form = reactive({ username: '', password: '' })
const loading = ref(false)

async function login() {
  if (loading.value || auth.changingSession) return
  if (!form.username || !form.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  
  fieldErrors.value = {}
  loading.value = true
  try {
    await auth.login({ ...form })
    ElMessage.success('登录成功')
    void router.replace(userRedirect(router, route.query.redirect))
  } catch (error) {
    if (error instanceof ApiError) fieldErrors.value = error.errors ?? {}
    if (!Object.keys(fieldErrors.value).length) ElMessage.error(userAuthErrorMessage(error, '请求失败，请稍后重试'))
  } finally {
    loading.value = false
  }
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
