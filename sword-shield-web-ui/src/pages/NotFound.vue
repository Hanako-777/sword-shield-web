<template>
  <div class="not-found">
    <p class="not-found-code">404</p>
    <h1 class="not-found-title">页面不存在</h1>
    <p class="not-found-desc">访问的地址可能已变更或输入有误，请返回首页继续浏览。</p>
    <div class="not-found-actions">
      <el-button type="primary" @click="goHome">返回首页</el-button>
      <el-button @click="goBack">返回上一页</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'

const router = useRouter()

/** 跳转回站点首页。 */
function goHome() {
  router.push('/')
}

/** 有浏览历史时返回上一页，否则回到首页。 */
function goBack() {
  if (window.history.length > 1) {
    router.back()
    return
  }
  router.push('/')
}
</script>

<style scoped>
.not-found {
  min-height: 60vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  padding: 48px 24px;
  text-align: center;
}

.not-found-code {
  font-size: 56px;
  font-weight: 700;
  line-height: 1;
  color: var(--ss-navy);
  letter-spacing: var(--ss-tracking-tight);
}

.not-found-title {
  margin-top: 16px;
  font-size: var(--ss-fs-h2);
  color: var(--ss-ink);
}

.not-found-desc {
  margin-top: 8px;
  font-size: var(--ss-fs-sm);
  color: var(--ss-muted);
}

.not-found-actions {
  margin-top: 24px;
  display: flex;
  gap: 12px;
}
</style>
