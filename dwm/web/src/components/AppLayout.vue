<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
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
}

interface NavGroup {
  title: string
  items: NavItem[]
}

const navGroups: NavGroup[] = [
  {
    title: '工作台',
    items: [
      { to: '/teams', label: '我的团队', desc: '切换 / 创建团队' },
      { to: '/team', label: '团队设置', desc: '成员与暂停控制' },
    ],
  },
  {
    title: '数据接入',
    items: [
      { to: '/connections', label: '连接管理', desc: 'Hive 连接与探活测试' },
      { to: '/catalog', label: '集群数据查询', desc: '库 / 表 / 采样' },
    ],
  },
  {
    title: '研发资产',
    items: [
      { to: '/projects', label: '项目', desc: '需求、设计文档' },
      { to: '/repositories', label: '代码库', desc: '脚本、元数据、样例' },
      { to: '/sql', label: 'HQL 执行', desc: '编辑并提交执行' },
      { to: '/executions', label: '执行历史', desc: '任务状态与结果' },
    ],
  },
  {
    title: '作业 DAG',
    items: [
      { to: '/dags', label: 'DAG 定义', desc: '节点与依赖编排' },
      { to: '/dag-runs', label: 'DAG 运行', desc: '拓扑、时间线与重跑' },
    ],
  },
  {
    title: '观测',
    items: [{ to: '/monitor', label: '监控与运维', desc: '队列、告警、探活、指引' }],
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
            <span class="nav-item-label">{{ item.label }}</span>
            <span class="nav-item-desc">{{ item.desc }}</span>
          </RouterLink>
        </div>
      </nav>
      <div class="sidebar-footer">
        <div>v1 · 仅执行前依赖 DAG</div>
        <div>作业 DAG / DAG 运行 / 节点运行</div>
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
          <el-tag v-if="teamStore.currentTeam" size="small" effect="plain" type="info">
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
  width: 224px;
  flex: 0 0 224px;
  display: flex;
  flex-direction: column;
  background: var(--dwm-sidebar-bg);
  color: var(--dwm-sidebar-text);
  overflow-y: auto;
}

.brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 18px 16px 14px;
  cursor: pointer;
}

.brand-logo {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: linear-gradient(135deg, #3b82f6, #1d4ed8);
  color: #fff;
  font-weight: 800;
  font-size: 15px;
  display: flex;
  align-items: center;
  justify-content: center;
  letter-spacing: 0.5px;
}

.brand-name {
  color: #f8fafc;
  font-weight: 600;
  font-size: 14px;
}

.brand-sub {
  font-size: 11px;
  color: #94a3b8;
  margin-top: 1px;
}

.nav {
  flex: 1;
  padding: 4px 10px 12px;
}

.nav-group {
  margin-top: 12px;
}

.nav-group-title {
  font-size: 11px;
  letter-spacing: 1px;
  color: #7c8aa0;
  padding: 4px 8px;
  text-transform: uppercase;
}

.nav-item {
  display: flex;
  flex-direction: column;
  padding: 7px 10px;
  margin-bottom: 2px;
  border-radius: 8px;
  color: var(--dwm-sidebar-text);
  text-decoration: none;
  transition: background 0.15s ease, color 0.15s ease;
}

.nav-item:hover {
  background: rgba(255, 255, 255, 0.06);
  color: #fff;
  text-decoration: none;
}

.nav-item.active {
  background: var(--dwm-sidebar-active);
  color: #fff;
}

.nav-item-label {
  font-size: 13.5px;
  font-weight: 600;
}

.nav-item-desc {
  font-size: 11px;
  color: #8fa0b8;
  margin-top: 1px;
}

.nav-item.active .nav-item-desc {
  color: #dbe7ff;
}

.sidebar-footer {
  padding: 12px 16px 16px;
  font-size: 11px;
  color: #64748b;
  line-height: 1.7;
  border-top: 1px solid rgba(255, 255, 255, 0.06);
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
  background: #fff;
  border-bottom: 1px solid var(--dwm-border);
}

.topbar-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--dwm-text);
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
  font-size: 12px;
  color: var(--dwm-text-secondary);
}

.user-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 8px 4px 4px;
  border-radius: 999px;
  cursor: pointer;
  border: 1px solid var(--dwm-border);
  background: #fff;
  outline: none;
}

.user-avatar {
  width: 26px;
  height: 26px;
  border-radius: 50%;
  background: #1d4ed8;
  color: #fff;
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
  font-size: 10px;
  font-weight: 700;
  color: #1d4ed8;
  background: #e8f1ff;
  border-radius: 4px;
  padding: 0 4px;
}

.caret {
  font-size: 10px;
  color: var(--dwm-text-muted);
}

.content {
  flex: 1;
  overflow: auto;
  padding: 18px 20px 28px;
}
</style>
