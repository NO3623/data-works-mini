<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { useTeamStore } from '@/stores/team'
import { describeError } from '@/utils/http'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const teamStore = useTeamStore()

const form = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })
const submitting = ref(false)
const errorText = ref('')

const forced = computed(() => userStore.mustChangePassword)

async function submit(): Promise<void> {
  errorText.value = ''
  if (!form.oldPassword || !form.newPassword) {
    errorText.value = '请填写原密码与新密码'
    return
  }
  if (form.newPassword.length < 8 || form.newPassword.length > 128) {
    errorText.value = '新密码长度需为 8–128 个字符'
    return
  }
  if (form.newPassword !== form.confirmPassword) {
    errorText.value = '两次输入的新密码不一致'
    return
  }
  if (form.newPassword === form.oldPassword) {
    errorText.value = '新密码不能与原密码相同'
    return
  }
  submitting.value = true
  const wasForced = forced.value
  try {
    await userStore.changePassword(form.oldPassword, form.newPassword)
    ElMessage.success('密码修改成功')
    if (!wasForced) {
      const redirect = typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/') ? route.query.redirect : '/teams'
      await router.replace(redirect)
    } else {
      await router.replace('/teams')
    }
  } catch (error) {
    errorText.value = describeError(error)
  } finally {
    submitting.value = false
  }
}

async function back(): Promise<void> {
  await router.replace('/teams')
}

async function logout(): Promise<void> {
  try {
    await ElMessageBox.confirm('确认退出当前登录会话？', '退出登录', {
      confirmButtonText: '退出',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await userStore.logout()
  } catch {
    // 即使后端退出失败也清理本地状态
  }
  await router.replace('/login')
}

function clearStaleSession(): void {
  teamStore.reset()
  userStore.clear()
}
</script>

<template>
  <div class="cp-page">
    <div class="cp-grid" aria-hidden="true"></div>
    <div class="cp-card">
      <div class="cp-eyebrow">SECURITY / 账号安全</div>
      <div class="cp-head">
        <div class="cp-logo">dwm</div>
        <div class="cp-head-text">
          <h2>{{ forced ? '首次登录：请修改初始密码' : '修改密码' }}</h2>
          <p class="muted">当前账号：{{ userStore.username || '—' }}</p>
        </div>
      </div>

      <div v-if="forced" class="hint-box warn" style="margin-bottom: 14px">
        出于安全要求，使用初始密码登录后必须先修改密码，之后才能访问平台其他页面。
      </div>

      <form class="form" @submit.prevent="submit">
        <label class="field">
          <span>原密码</span>
          <el-input
            v-model="form.oldPassword"
            type="password"
            size="large"
            show-password
            placeholder="请输入当前密码"
            autocomplete="current-password"
          />
        </label>
        <label class="field">
          <span>新密码</span>
          <el-input
            v-model="form.newPassword"
            type="password"
            size="large"
            show-password
            placeholder="8–128 个字符"
            autocomplete="new-password"
          />
        </label>
        <label class="field">
          <span>确认新密码</span>
          <el-input
            v-model="form.confirmPassword"
            type="password"
            size="large"
            show-password
            placeholder="再次输入新密码"
            autocomplete="new-password"
            @keyup.enter="submit"
          />
        </label>
        <div v-if="errorText" class="hint-box danger">{{ errorText }}</div>
        <div class="actions">
          <el-button type="primary" size="large" native-type="submit" :loading="submitting">确认修改</el-button>
          <el-button v-if="!forced" size="large" @click="back">返回</el-button>
          <el-button v-if="forced" size="large" text @click="logout">退出登录</el-button>
        </div>
      </form>

      <div v-if="forced" class="footer-tip">
        <el-button link type="info" size="small" @click="clearStaleSession">会话异常？清理本地状态</el-button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.cp-page {
  position: relative;
  min-height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px;
  overflow: hidden;
  background-color: #141518;
  background-image: radial-gradient(circle at 16% 10%, rgba(194, 65, 28, 0.22) 0%, transparent 42%),
    radial-gradient(circle at 86% 90%, rgba(214, 196, 160, 0.08) 0%, transparent 45%);
}

.cp-grid {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image: linear-gradient(rgba(251, 247, 236, 0.045) 1px, transparent 1px),
    linear-gradient(90deg, rgba(251, 247, 236, 0.045) 1px, transparent 1px);
  background-size: 32px 32px;
  mask-image: linear-gradient(180deg, #000 0%, rgba(0, 0, 0, 0.55) 100%);
}

.cp-card {
  position: relative;
  z-index: 1;
  width: 460px;
  background: #fffdf8;
  border: 1px solid #2b2c30;
  border-top: 4px solid var(--dwm-primary);
  border-radius: 8px;
  padding: 24px 28px 20px;
  box-shadow: 12px 12px 0 rgba(0, 0, 0, 0.32), 0 24px 60px rgba(0, 0, 0, 0.45);
  animation: cp-in 0.45s cubic-bezier(0.2, 0.7, 0.2, 1) both;
}

@keyframes cp-in {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .cp-card {
    animation: none;
  }
}

.cp-eyebrow {
  font-family: var(--dwm-font-mono);
  font-size: 10.5px;
  font-weight: 700;
  letter-spacing: 0.16em;
  color: var(--dwm-primary);
  margin-bottom: 12px;
}

.cp-head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 16px;
}

.cp-logo {
  width: 46px;
  height: 46px;
  flex: none;
  border-radius: 4px;
  background: var(--dwm-ink);
  color: #fbf7ec;
  font-family: var(--dwm-font-display);
  font-weight: 700;
  font-size: 17px;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 3px 3px 0 rgba(194, 65, 28, 0.35);
}

.cp-head h2 {
  margin: 0;
  font-family: var(--dwm-font-display);
  font-size: 20px;
  font-weight: 700;
  color: var(--dwm-text);
  line-height: 1.3;
}

.cp-head p {
  margin: 3px 0 0;
  font-size: 12.5px;
}

.form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 4px;
}

.footer-tip {
  margin-top: 14px;
  text-align: right;
}
</style>
