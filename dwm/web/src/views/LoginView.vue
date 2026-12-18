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
    <div class="login-hero">
      <div class="hero-badge">dwm</div>
      <h1>data-works-mini</h1>
      <p class="hero-sub">短尾猫 · 数据开发作业平台</p>
      <ul class="hero-points">
        <li>HQL 脚本资产化：版本、Diff、回滚</li>
        <li>READ / WRITE 分类执行，共享队列与配额</li>
        <li>作业 DAG 依赖编排、拓扑与时间线观测</li>
        <li>集群数据查询、监控告警与运维指引留痕</li>
      </ul>
      <div class="hero-note">会话使用 HttpOnly Cookie 与 CSRF 令牌保护；凭据加密存储，页面不回显密码。</div>
    </div>

    <div class="login-card">
      <div class="card-head">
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
            <div class="form-tip muted">首个管理员账号使用启动时配置的初始密码登录，登录后必须修改密码。</div>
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
            <div class="form-tip muted">注册接口可能被服务端关闭（返回 403），此时请联系管理员创建账号。</div>
          </form>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  min-height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 48px;
  padding: 32px;
  background: radial-gradient(circle at 15% 15%, #1e3a8a 0%, #0f172a 45%, #0b1222 100%);
}

.login-hero {
  width: 420px;
  color: #cbd5e1;
}

.hero-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 56px;
  height: 56px;
  border-radius: 14px;
  background: linear-gradient(135deg, #3b82f6, #1d4ed8);
  color: #fff;
  font-weight: 800;
  font-size: 20px;
  letter-spacing: 1px;
  margin-bottom: 18px;
}

.login-hero h1 {
  margin: 0;
  font-size: 30px;
  color: #f8fafc;
  letter-spacing: 0.5px;
}

.hero-sub {
  margin: 6px 0 22px;
  color: #93c5fd;
  font-size: 15px;
}

.hero-points {
  margin: 0 0 22px;
  padding-left: 18px;
  line-height: 2;
  font-size: 14px;
}

.hero-note {
  font-size: 12.5px;
  color: #94a3b8;
  border-left: 2px solid #3b82f6;
  padding-left: 10px;
  line-height: 1.7;
}

.login-card {
  width: 420px;
  background: #fff;
  border-radius: 16px;
  padding: 26px 28px 24px;
  box-shadow: 0 24px 60px rgba(2, 6, 23, 0.45);
}

.card-head h2 {
  margin: 0;
  font-size: 22px;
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
}

.form-tip {
  font-size: 12px;
  line-height: 1.6;
}
</style>
