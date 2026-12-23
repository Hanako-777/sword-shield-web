<template>
  <main class="recovery-page">
    <section class="recovery-card" aria-labelledby="recovery-title">
      <h1 id="recovery-title">
        无法恢复后台登录
      </h1>
      <p role="alert">
        {{ auth.recoveryError || '暂时无法确认后台会话，请重试。' }}
      </p>
      <el-button type="primary" :loading="loading" @click="retry">
        重试
      </el-button>
      <router-link :to="{ path: '/admin/login', query: { redirect: route.query.redirect } }">
        前往登录页
      </router-link>
    </section>
  </main>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { adminRedirect } from './navigation'
import { useAdminAuthStore } from './store'

const auth = useAdminAuthStore()
const router = useRouter()
const route = useRoute()
const loading = ref(false)

/** 让路由守卫再次请求 me，并根据服务端结果决定去向。 */
async function retry() {
  loading.value = true
  try {
    await router.replace(adminRedirect(router, route.query.redirect))
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.recovery-page {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  background: var(--ss-bg-soft);
}

.recovery-card {
  width: min(100%, 440px);
  padding: 32px;
  border: 1px solid var(--ss-line-strong);
  border-radius: var(--ss-r-sm);
  background: var(--ss-bg);
}

h1 {
  margin-top: 0;
  font-size: var(--ss-fs-h3);
  color: var(--ss-navy);
}

p {
  margin-bottom: 24px;
  color: var(--ss-muted);
  overflow-wrap: anywhere;
}

a {
  margin-left: 16px;
  color: var(--ss-navy);
}
</style>
