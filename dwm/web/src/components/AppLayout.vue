<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  Collection,
  Connection,
  EditPen,
  Folder,
  List,
  Monitor,
  Search,
  Setting,
  Share,
  User,
  VideoPlay,
} from '@element-plus/icons-vue'
import { useUserStore } from '@/stores/user'
import { useTeamStore } from '@/stores/team'
import { describeError } from '@/utils/http'
import { roleLabel } from '@/utils/labels'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const teamStore = useTeamStore()

const switching = ref(false)

interface NavItem {
  to: string
  label: string
  desc: string
  icon: unknown
}

interface NavGroup {
  title: string
  items: NavItem[]
}

const navGroups: NavGroup[] = [
  {
    title: '工作台',
    items: [
      { to: '/teams', label: '我的团队', desc: '切换 / 创建团队', icon: User },
      { to: '/team', label: '团队设置', desc: '成员与暂停控制', icon: Setting },
    ],
  },
  {
    title: '数据接入',
    items: [
      { to: '/connections', label: '连接管理', desc: 'Hive 连接与探活测试', icon: Connection },
      { to: '/catalog', label: '集群数据查询', desc: '库 / 表 / 采样', icon: Search },
    ],
  },
  {
    title: '研发资产',
    items: [
      { to: '/projects', label: '项目', desc: '需求、设计文档', icon: Folder },
      { to: '/repositories', label: '代码库', desc: '脚本、元数据、样例', icon: Collection },
      { to: '/sql', label: 'HQL 执行', desc: '编辑并提交执行', icon: EditPen },
      { to: '/executions', label: '执行历史', desc: '任务状态与结果', icon: List },
    ],
  },
  {
    title: '作业 DAG',
    items: [
      { to: '/dags', label: 'DAG 定义', desc: '节点与依赖编排', icon: Share },
      { to: '/dag-runs', label: 'DAG 运行', desc: '拓扑、时间线与重跑', icon: VideoPlay },
    ],
  },
  {
    title: '观测',
    items: [{ to: '/monitor', label: '监控与运维', desc: '队列、告警、探活、指引', icon: Monitor }],
  },
]

const viewKey = computed(() => `${teamStore.currentTeamId ?? 0}:${route.fullPath}`)
const activePath = computed(() => {
  const path = route.path
  if (path.startsWith('/projects')) return '/projects'
  if (path.startsWith('/repositories')) return '/repositories'
  if (path.startsWith('/executions')) return '/executions'
  if (path.startsWith('/dag-runs')) return '/dag-runs'
  return path
})

const selectedTeamId = computed<number | undefined>({
  get: () => (teamStore.currentTeamId === null ? undefined : teamStore.currentTeamId),
  set: () => undefined,
})

onMounted(async () => {
  if (!teamStore.teamsLoaded) {
    try {
      await teamStore.loadTeams()
    } catch (error) {
      ElMessage.error(describeError(error))
    }
  }
})

async function handleTeamChange(teamId: number): Promise<void> {
  if (teamId === teamStore.currentTeamId) return
  switching.value = true
  try {
    await teamStore.selectTeam(teamId)
    ElMessage.success(`已切换到团队：${teamStore.currentTeamName}`)
  } catch (error) {
    ElMessage.error(describeError(error))
    if (route.meta.requiresTeam) await router.replace({ path: '/teams', query: { needTeam: '1' } })
  } finally {
    switching.value = false
  }
}

async function handleUserCommand(command: string): Promise<void> {
  if (command === 'password') {
    await router.push('/change-password')
    return
  }
  if (command === 'logout') {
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
      ElMessage.success('已退出登录')
    } catch (error) {
      ElMessage.warning(describeError(error))
    }
    await router.replace('/login')
  }
}
</script>

<template>
  <div class="layout">
    <aside class="sidebar">
      <div class="brand" @click="router.push('/teams')">
        <div class="brand-logo">dwm</div>
        <div class="brand-text">
          <div class="brand-name">data-works-mini</div>
          <div class="brand-sub">短尾猫 · 数据开发作业平台</div>
        </div>
      </div>
      <nav class="nav">
        <div v-for="group in navGroups" :key="group.title" class="nav-group">
          <div class="nav-group-title">{{ group.title }}</div>
          <RouterLink
            v-for="item in group.items"
            :key="item.to"
            :to="item.to"
            class="nav-item"
            :class="{ active: activePath === item.to }"
            :title="item.desc"
          >
            <el-icon class="nav-item-icon"><component :is="item.icon" /></el-icon>
            <span class="nav-item-label">{{ item.label }}</span>
          </RouterLink>
        </div>
      </nav>
      <div class="sidebar-footer">
        <div class="footer-line">v1 · 仅执行前依赖 DAG</div>
        <div class="footer-line dim">作业 DAG / DAG 运行 / 节点运行</div>
      </div>
    </aside>

    <div class="main">
      <header class="topbar">
        <div class="topbar-left">
          <span class="topbar-title">{{ typeof route.meta.title === 'string' ? route.meta.title : '' }}</span>
        </div>
        <div class="topbar-right">
          <div class="team-switch">
            <span class="team-switch-label">当前团队</span>
            <el-select
              :model-value="selectedTeamId"
              :loading="teamStore.loading || switching"
              placeholder="未选择团队"
              filterable
              style="width: 210px"
              @change="handleTeamChange"
            >
              <el-option v-for="team in teamStore.teams" :key="team.id" :label="team.name" :value="team.id">
                <span>{{ team.name }}</span>
                <span class="muted" style="margin-left: 8px; font-size: 12px">{{ team.code }}</span>
              </el-option>
            </el-select>
            <el-tag v-if="teamStore.currentTeam?.paused" type="warning" size="small" effect="dark">已暂停</el-tag>
          </div>
          <el-tag v-if="teamStore.currentTeam" size="small" effect="plain" type="info" class="role-tag">
            {{ userStore.isAdmin ? '平台 ADMIN（视同全部角色）' : roleLabel(teamStore.currentRole) }}
          </el-tag>
          <el-dropdown trigger="click" @command="handleUserCommand">
            <span class="user-chip">
              <span class="user-avatar">{{ (userStore.username || '?').slice(0, 1).toUpperCase() }}</span>
              <span class="user-name">{{ userStore.username }}</span>
              <span v-if="userStore.isAdmin" class="user-role">ADMIN</span>
              <span class="caret">▾</span>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="password">修改密码</el-dropdown-item>
                <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>
      <main class="content">
        <RouterView :key="viewKey" />
      </main>
    </div>
  </div>
</template>

<style scoped>
.layout {
  display: flex;
  height: 100%;
  min-width: 1180px;
  background: var(--dwm-bg);
}

.sidebar {
  width: 226px;
  flex: 0 0 226px;
  display: flex;
  flex-direction: column;
  background-color: var(--dwm-sidebar-bg);
  background-image: linear-gradient(180deg, rgba(255, 253, 248, 0.03) 0%, transparent 38%),
    repeating-linear-gradient(135deg, rgba(255, 253, 248, 0.018) 0 1px, transparent 1px 9px);
  color: var(--dwm-sidebar-text);
  overflow-y: auto;
  border-right: 1px solid #0c0d10;
}

.brand {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 18px 16px 16px;
  cursor: pointer;
  border-bottom: 1px solid rgba(255, 253, 248, 0.08);
}

.brand-logo {
  width: 40px;
  height: 40px;
  flex: none;
  border-radius: 4px;
  background: var(--dwm-primary);
  color: #fffdf8;
  font-family: var(--dwm-font-display);
  font-weight: 700;
  font-size: 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  letter-spacing: 0.02em;
  box-shadow: 3px 3px 0 rgba(255, 253, 248, 0.16);
}

.brand-name {
  color: #fbf7ec;
  font-family: var(--dwm-font-display);
  font-weight: 700;
  font-size: 15px;
  letter-spacing: 0.01em;
  white-space: nowrap;
}

.brand-sub {
  font-family: var(--dwm-font-mono);
  font-size: 10px;
  letter-spacing: 0.02em;
  color: #9b9588;
  margin-top: 2px;
  white-space: nowrap;
}

.nav {
  flex: 1;
  padding: 4px 10px 12px;
}

.nav-group {
  margin-top: 14px;
}

.nav-group-title {
  display: flex;
  align-items: center;
  gap: 7px;
  font-family: var(--dwm-font-mono);
  font-size: 9.5px;
  letter-spacing: 0.18em;
  color: #7c776b;
  padding: 4px 8px 6px;
  text-transform: uppercase;
}

.nav-group-title::after {
  content: '';
  flex: 1;
  height: 1px;
  background: rgba(255, 253, 248, 0.07);
}

.nav-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 10px;
  margin-bottom: 2px;
  border-radius: 4px;
  color: var(--dwm-sidebar-text);
  text-decoration: none;
  transition: background 0.16s ease, color 0.16s ease, padding-left 0.16s ease;
}

.nav-item:hover {
  background: rgba(255, 253, 248, 0.06);
  color: #fffdf8;
  text-decoration: none;
  padding-left: 13px;
}

.nav-item.active {
  background: rgba(194, 65, 28, 0.2);
  color: #fffdf8;
  box-shadow: inset 3px 0 0 #e06a44;
}

.nav-item-icon {
  font-size: 15px;
  color: #9b9588;
  transition: color 0.16s ease;
}

.nav-item:hover .nav-item-icon {
  color: #e5dccb;
}

.nav-item.active .nav-item-icon {
  color: #f09a79;
}

.nav-item-label {
  font-size: 13.5px;
  font-weight: 600;
  letter-spacing: 0.01em;
}

.sidebar-footer {
  padding: 12px 16px 16px;
  font-family: var(--dwm-font-mono);
  font-size: 10px;
  color: #7c776b;
  line-height: 1.75;
  border-top: 1px solid rgba(255, 253, 248, 0.08);
}

.sidebar-footer .dim {
  color: #5d5950;
}

.main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}

.topbar {
  height: 58px;
  flex: 0 0 58px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 20px;
  background: var(--dwm-panel);
  border-bottom: 1px solid var(--dwm-border-strong);
  box-shadow: 0 2px 0 rgba(23, 24, 28, 0.03);
}

.topbar-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.topbar-left::before {
  content: '';
  width: 8px;
  height: 8px;
  background: var(--dwm-primary);
  flex: none;
}

.topbar-title {
  font-family: var(--dwm-font-display);
  font-size: 16px;
  font-weight: 700;
  color: var(--dwm-text);
  letter-spacing: 0.02em;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 12px;
}

.team-switch {
  display: flex;
  align-items: center;
  gap: 6px;
}

.team-switch-label {
  font-family: var(--dwm-font-mono);
  font-size: 10.5px;
  letter-spacing: 0.08em;
  color: var(--dwm-text-secondary);
}

.role-tag {
  font-family: var(--dwm-font-mono);
  font-size: 11px;
}

.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 3px 8px 3px 3px;
  border-radius: 4px;
  cursor: pointer;
  border: 1px solid var(--dwm-border-strong);
  background: var(--dwm-panel);
  outline: none;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.user-chip:hover {
  border-color: var(--dwm-primary);
  box-shadow: 2px 2px 0 rgba(194, 65, 28, 0.15);
}

.user-avatar {
  width: 26px;
  height: 26px;
  border-radius: 3px;
  background: var(--dwm-ink);
  color: #fbf7ec;
  font-family: var(--dwm-font-mono);
  font-size: 12px;
  font-weight: 700;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.user-name {
  font-size: 13px;
  font-weight: 600;
  color: var(--dwm-text);
}

.user-role {
  font-family: var(--dwm-font-mono);
  font-size: 9.5px;
  font-weight: 700;
  letter-spacing: 0.06em;
  color: var(--dwm-primary);
  background: var(--dwm-primary-soft);
  border-radius: 3px;
  padding: 1px 4px;
}

.caret {
  font-size: 10px;
  color: var(--dwm-text-muted);
}

.content {
  flex: 1;
  overflow: auto;
  padding: 20px 22px 32px;
  background-color: var(--dwm-bg);
  background-image: linear-gradient(var(--dwm-bg-grid) 1px, transparent 1px),
    linear-gradient(90deg, var(--dwm-bg-grid) 1px, transparent 1px);
  background-size: 28px 28px;
  background-attachment: local;
}
</style>
