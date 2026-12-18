import { createRouter, createWebHistory } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { useTeamStore } from '@/stores/team'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'login',
    component: () => import('@/views/LoginView.vue'),
    meta: { public: true, title: '登录' },
  },
  {
    path: '/change-password',
    name: 'change-password',
    component: () => import('@/views/ChangePasswordView.vue'),
    meta: { requiresAuth: true, title: '修改密码' },
  },
  {
    path: '/',
    component: () => import('@/components/AppLayout.vue'),
    meta: { requiresAuth: true },
    children: [
      { path: '', redirect: '/teams' },
      {
        path: 'teams',
        name: 'teams',
        component: () => import('@/views/TeamsView.vue'),
        meta: { title: '我的团队' },
      },
      {
        path: 'team',
        name: 'team-detail',
        component: () => import('@/views/TeamDetailView.vue'),
        meta: { requiresTeam: true, title: '团队成员与设置' },
      },
      {
        path: 'connections',
        name: 'connections',
        component: () => import('@/views/ConnectionsView.vue'),
        meta: { requiresTeam: true, title: '连接管理' },
      },
      {
        path: 'projects',
        name: 'projects',
        component: () => import('@/views/ProjectsView.vue'),
        meta: { requiresTeam: true, title: '项目' },
      },
      {
        path: 'projects/:projectId(\\d+)',
        name: 'project-detail',
        component: () => import('@/views/ProjectDetailView.vue'),
        meta: { requiresTeam: true, title: '项目详情' },
      },
      {
        path: 'repositories',
        name: 'repositories',
        component: () => import('@/views/RepositoriesView.vue'),
        meta: { requiresTeam: true, title: '代码库' },
      },
      {
        path: 'repositories/:repositoryId(\\d+)',
        name: 'repository-detail',
        component: () => import('@/views/RepositoryDetailView.vue'),
        meta: { requiresTeam: true, title: '代码库详情' },
      },
      {
        path: 'sql',
        name: 'sql',
        component: () => import('@/views/SqlExecuteView.vue'),
        meta: { requiresTeam: true, title: 'HQL 执行' },
      },
      {
        path: 'executions',
        name: 'executions',
        component: () => import('@/views/ExecutionsView.vue'),
        meta: { requiresTeam: true, title: '执行历史' },
      },
      {
        path: 'executions/:taskId(\\d+)',
        name: 'execution-detail',
        component: () => import('@/views/ExecutionDetailView.vue'),
        meta: { requiresTeam: true, title: '执行详情' },
      },
      {
        path: 'dags',
        name: 'dags',
        component: () => import('@/views/DagDefinitionsView.vue'),
        meta: { requiresTeam: true, title: '作业 DAG 定义' },
      },
      {
        path: 'dag-runs',
        name: 'dag-runs',
        component: () => import('@/views/DagRunsView.vue'),
        meta: { requiresTeam: true, title: 'DAG 运行' },
      },
      {
        path: 'dag-runs/:runId(\\d+)',
        name: 'dag-run-detail',
        component: () => import('@/views/DagRunDetailView.vue'),
        meta: { requiresTeam: true, title: 'DAG 运行详情' },
      },
      {
        path: 'catalog',
        name: 'catalog',
        component: () => import('@/views/CatalogView.vue'),
        meta: { requiresTeam: true, title: '集群数据查询' },
      },
      {
        path: 'monitor',
        name: 'monitor',
        component: () => import('@/views/MonitorView.vue'),
        meta: { requiresTeam: true, title: '监控与运维' },
      },
    ],
  },
  { path: '/:pathMatch(.*)*', redirect: '/teams' },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior() {
    return { top: 0 }
  },
})

router.beforeEach(async (to) => {
  const userStore = useUserStore()
  const teamStore = useTeamStore()

  if (to.meta.public) {
    await userStore.ensureLoaded()
    if (userStore.isAuthenticated) {
      const redirect = typeof to.query.redirect === 'string' ? to.query.redirect : ''
      if (userStore.mustChangePassword) return { path: '/change-password' }
      return redirect && redirect.startsWith('/') ? redirect : { path: '/teams' }
    }
    return true
  }

  await userStore.ensureLoaded()
  if (!userStore.isAuthenticated) {
    return { path: '/login', query: to.fullPath && to.fullPath !== '/' ? { redirect: to.fullPath } : {} }
  }

  // 首次登录必须改密：除修改密码页外全部拦截
  if (userStore.mustChangePassword && to.name !== 'change-password') {
    return { path: '/change-password' }
  }

  if (to.meta.requiresTeam) {
    if (teamStore.currentTeamId === null) {
      if (!teamStore.teamsLoaded) await teamStore.loadTeams().catch(() => undefined)
      return { path: '/teams', query: { needTeam: '1' } }
    }
    try {
      await teamStore.ensureCurrentLoaded()
    } catch {
      teamStore.reset()
      return { path: '/teams', query: { needTeam: '1' } }
    }
    if (!teamStore.currentTeam) {
      return { path: '/teams', query: { needTeam: '1' } }
    }
  }

  return true
})

router.afterEach((to) => {
  const title = typeof to.meta.title === 'string' ? to.meta.title : ''
  document.title = title ? `${title} · dwm` : 'dwm · 数据开发作业平台'
})

export default router
