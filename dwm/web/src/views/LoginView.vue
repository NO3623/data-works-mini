<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import { describeError } from '@/utils/http'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const tab = ref<'login' | 'register'>('login')
const submitting = ref(false)
const errorText = ref('')

const loginForm = reactive({ username: '', password: '' })
const registerForm = reactive({ username: '', password: '', confirmPassword: '', displayName: '' })

const heroPoints = [
  'HQL 脚本资产化：版本、Diff、回滚',
  'READ / WRITE 分类执行，共享队列与配额',
  '作业 DAG 依赖编排、拓扑与时间线观测',
  '集群数据查询、监控告警与运维指引留痕',
]

function safeRedirect(): string {
  const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : ''
  return redirect && redirect.startsWith('/') && !redirect.startsWith('/login') ? redirect : '/teams'
}

async function handleLogin(): Promise<void> {
  errorText.value = ''
  const username = loginForm.username.trim()
  if (!username || !loginForm.password) {
    errorText.value = '请输入用户名和密码'
    return
  }
  submitting.value = true
  try {
    const response = await userStore.login({ username, password: loginForm.password })
    if (response.mustChangePassword) {
      ElMessage.warning('首次登录需要修改初始密码')
      await router.replace('/change-password')
      return
    }
    ElMessage.success(`欢迎回来，${response.principal.username}`)
    await router.replace(safeRedirect())
  } catch (error) {
    errorText.value = describeError(error)
  } finally {
    submitting.value = false
  }
}

async function handleRegister(): Promise<void> {
  errorText.value = ''
  const username = registerForm.username.trim()
  if (username.length < 3 || username.length > 64) {
    errorText.value = '用户名长度需为 3–64 个字符'
    return
  }
  if (registerForm.password.length < 8 || registerForm.password.length > 128) {
    errorText.value = '密码长度需为 8–128 个字符'
    return
  }
  if (registerForm.password !== registerForm.confirmPassword) {
    errorText.value = '两次输入的密码不一致'
    return
  }
  submitting.value = true
  try {
    await userStore.register({
      username,
      password: registerForm.password,
      displayName: registerForm.displayName.trim() || undefined,
    })
    ElMessage.success('注册成功，请使用新账号登录')
    loginForm.username = username
    loginForm.password = ''
    registerForm.password = ''
    registerForm.confirmPassword = ''
    tab.value = 'login'
  } catch (error) {
    errorText.value = describeError(error)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-grid" aria-hidden="true"></div>
    <div class="login-hero">
      <div class="hero-top">
        <div class="hero-badge">dwm</div>
        <div class="hero-kicker">
          <span>DATA-WORKS-MINI</span>
          <span class="hero-kicker-dim">ISSUE 01 / 数据开发作业平台</span>
        </div>
      </div>
      <h1>data-works-mini</h1>
      <p class="hero-sub">短尾猫 · 数据开发作业平台</p>
      <ul class="hero-points">
        <li v-for="(point, index) in heroPoints" :key="index">
          <span class="point-num">{{ String(index + 1).padStart(2, '0') }}</span>
          <span class="point-text">{{ point }}</span>
        </li>
      </ul>
      <div class="hero-note">
        <span class="note-mark" aria-hidden="true"></span>
        <span>会话使用 HttpOnly Cookie 与 CSRF 令牌保护；凭据加密存储，页面不回显密码。</span>
      </div>
    </div>

    <div class="login-card">
      <div class="card-head">
        <div class="card-eyebrow">ACCESS / 账号入口</div>
        <h2>{{ tab === 'login' ? '登录' : '注册账号' }}</h2>
        <p class="muted">{{ tab === 'login' ? '使用本地账号登录平台' : '注册后需使用新账号登录；若管理员关闭本地注册将无法提交' }}</p>
      </div>

      <el-tabs v-model="tab" stretch @tab-change="errorText = ''">
        <el-tab-pane label="登录" name="login">
          <form class="form" @submit.prevent="handleLogin">
            <label class="field">
              <span>用户名</span>
              <el-input v-model="loginForm.username" placeholder="用户名" size="large" autocomplete="username" clearable />
            </label>
            <label class="field">
              <span>密码</span>
              <el-input
                v-model="loginForm.password"
                type="password"
                placeholder="密码"
                size="large"
                show-password
                autocomplete="current-password"
                @keyup.enter="handleLogin"
              />
            </label>
            <div v-if="errorText" class="hint-box danger">{{ errorText }}</div>
            <el-button type="primary" size="large" native-type="submit" :loading="submitting" class="submit-btn">
              登录
            </el-button>
            <div class="form-tip">首个管理员账号使用启动时配置的初始密码登录，登录后必须修改密码。</div>
          </form>
        </el-tab-pane>

        <el-tab-pane label="注册" name="register">
          <form class="form" @submit.prevent="handleRegister">
            <label class="field">
              <span>用户名</span>
              <el-input v-model="registerForm.username" placeholder="3–64 个字符" size="large" autocomplete="username" clearable />
            </label>
            <label class="field">
              <span>显示名（可选）</span>
              <el-input v-model="registerForm.displayName" placeholder="例如：张三" size="large" clearable />
            </label>
            <label class="field">
              <span>密码</span>
              <el-input
                v-model="registerForm.password"
                type="password"
                placeholder="8–128 个字符"
                size="large"
                show-password
                autocomplete="new-password"
              />
            </label>
            <label class="field">
              <span>确认密码</span>
              <el-input
                v-model="registerForm.confirmPassword"
                type="password"
                placeholder="再次输入密码"
                size="large"
                show-password
                autocomplete="new-password"
                @keyup.enter="handleRegister"
              />
            </label>
            <div v-if="errorText" class="hint-box danger">{{ errorText }}</div>
            <el-button type="primary" size="large" native-type="submit" :loading="submitting" class="submit-btn">
              注册
            </el-button>
            <div class="form-tip">注册接口可能被服务端关闭（返回 403），此时请联系管理员创建账号。</div>
          </form>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  position: relative;
  min-height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 72px;
  padding: 40px 32px;
  overflow: hidden;
  background-color: #141518;
  background-image: radial-gradient(circle at 12% 8%, rgba(194, 65, 28, 0.22) 0%, transparent 42%),
    radial-gradient(circle at 88% 92%, rgba(214, 196, 160, 0.08) 0%, transparent 45%);
}

.login-grid {
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image: linear-gradient(rgba(251, 247, 236, 0.045) 1px, transparent 1px),
    linear-gradient(90deg, rgba(251, 247, 236, 0.045) 1px, transparent 1px);
  background-size: 32px 32px;
  mask-image: linear-gradient(180deg, #000 0%, rgba(0, 0, 0, 0.55) 100%);
}

.login-hero {
  position: relative;
  z-index: 1;
  width: 440px;
  color: #d8d2c4;
  animation: hero-in 0.5s cubic-bezier(0.2, 0.7, 0.2, 1) both;
}

@keyframes hero-in {
  from {
    opacity: 0;
    transform: translateY(12px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.hero-top {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 26px;
}

.hero-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 52px;
  height: 52px;
  flex: none;
  border-radius: 4px;
  background: var(--dwm-primary);
  color: #fffdf8;
  font-family: var(--dwm-font-display);
  font-weight: 700;
  font-size: 19px;
  letter-spacing: 0.02em;
  box-shadow: 4px 4px 0 rgba(251, 247, 236, 0.16);
}

.hero-kicker {
  display: flex;
  flex-direction: column;
  gap: 3px;
  font-family: var(--dwm-font-mono);
  font-size: 10.5px;
  font-weight: 700;
  letter-spacing: 0.18em;
  color: #e3dccd;
}

.hero-kicker-dim {
  font-weight: 400;
  letter-spacing: 0.08em;
  color: #8f8a7d;
}

.login-hero h1 {
  margin: 0;
  font-family: var(--dwm-font-display);
  font-size: 46px;
  font-weight: 700;
  line-height: 1.1;
  letter-spacing: 0.005em;
  color: #fbf7ec;
}

.hero-sub {
  margin: 12px 0 28px;
  padding-bottom: 20px;
  border-bottom: 1px solid rgba(251, 247, 236, 0.16);
  color: #e2a78e;
  font-size: 15px;
  letter-spacing: 0.04em;
}

.hero-points {
  list-style: none;
  margin: 0 0 28px;
  padding: 0;
}

.hero-points li {
  display: flex;
  align-items: baseline;
  gap: 14px;
  padding: 9px 0;
  border-bottom: 1px solid rgba(251, 247, 236, 0.09);
  font-size: 13.5px;
  color: #d8d2c4;
}

.point-num {
  flex: none;
  font-family: var(--dwm-font-mono);
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.08em;
  color: #e06a44;
}

.hero-note {
  display: flex;
  gap: 10px;
  font-size: 12px;
  line-height: 1.7;
  color: #9b9588;
}

.note-mark {
  flex: none;
  width: 3px;
  align-self: stretch;
  background: var(--dwm-primary);
}

.login-card {
  position: relative;
  z-index: 1;
  width: 420px;
  background: #fffdf8;
  border: 1px solid #2b2c30;
  border-top: 4px solid var(--dwm-primary);
  border-radius: 8px;
  padding: 26px 28px 24px;
  box-shadow: 12px 12px 0 rgba(0, 0, 0, 0.32), 0 24px 60px rgba(0, 0, 0, 0.45);
  animation: card-in 0.5s cubic-bezier(0.2, 0.7, 0.2, 1) 0.12s both;
}

@keyframes card-in {
  from {
    opacity: 0;
    transform: translateY(16px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .login-hero,
  .login-card {
    animation: none;
  }
}

.card-eyebrow {
  font-family: var(--dwm-font-mono);
  font-size: 10.5px;
  font-weight: 700;
  letter-spacing: 0.16em;
  color: var(--dwm-primary);
  margin-bottom: 4px;
}

.card-head h2 {
  margin: 0;
  font-family: var(--dwm-font-display);
  font-size: 24px;
  font-weight: 700;
  color: var(--dwm-text);
}

.card-head p {
  margin: 4px 0 10px;
  font-size: 12.5px;
}

.form {
  display: flex;
  flex-direction: column;
  gap: 14px;
  padding-top: 6px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;
  color: var(--dwm-text-secondary);
}

.submit-btn {
  width: 100%;
  margin-top: 4px;
  letter-spacing: 0.04em;
}

.form-tip {
  padding-left: 10px;
  border-left: 2px solid var(--dwm-border-strong);
  font-size: 12px;
  line-height: 1.65;
  color: var(--dwm-text-muted);
}
</style>
