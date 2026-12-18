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
    <div class="cp-card">
      <div class="cp-head">
        <div class="cp-logo">dwm</div>
        <div>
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
  min-height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 32px;
  background: radial-gradient(circle at 20% 10%, #1e3a8a 0%, #0f172a 50%, #0b1222 100%);
}

.cp-card {
  width: 460px;
  background: #fff;
  border-radius: 16px;
  padding: 26px 28px 20px;
  box-shadow: 0 24px 60px rgba(2, 6, 23, 0.45);
}

.cp-head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 14px;
}

.cp-logo {
  width: 46px;
  height: 46px;
  border-radius: 12px;
  background: linear-gradient(135deg, #3b82f6, #1d4ed8);
  color: #fff;
  font-weight: 800;
  display: flex;
  align-items: center;
  justify-content: center;
}

.cp-head h2 {
  margin: 0;
  font-size: 19px;
}

.cp-head p {
  margin: 2px 0 0;
  font-size: 12.5px;
}

.form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
  color: var(--dwm-text-secondary);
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
