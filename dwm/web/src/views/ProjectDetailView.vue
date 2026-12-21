<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { ConnectionView, Project, Requirement } from '@/types/api'
import * as projectApi from '@/api/projects'
import * as connectionApi from '@/api/connections'
import RequirementPanel from '@/components/project/RequirementPanel.vue'
import DesignDocPanel from '@/components/project/DesignDocPanel.vue'
import RepositoryPanel from '@/components/project/RepositoryPanel.vue'
import PageGuide from '@/components/PageGuide.vue'
import { useTeamStore } from '@/stores/team'
import { describeError } from '@/utils/http'

const route = useRoute()
const router = useRouter()
const teamStore = useTeamStore()

const projectId = computed(() => Number(route.params.projectId))
const teamId = computed(() => teamStore.currentTeamId ?? 0)

const project = ref<Project | null>(null)
const requirements = ref<Requirement[]>([])
const connections = ref<ConnectionView[]>([])
const projects = ref<Project[]>([])

const loading = ref(false)
const loadError = ref('')
const reqLoading = ref(false)
const activeTab = ref<'requirements' | 'docs' | 'repos'>('requirements')

const canEdit = computed(() => teamStore.can('DEVELOPER'))
const canForce = computed(() => teamStore.can('OWNER'))

const guideLead = computed(() => {
  const desc = project.value?.description || '暂无项目描述'
  if (!project.value) return desc
  return `${desc} · 负责人 ID ${project.value.ownerId ?? '—'} · 当前团队 ${teamStore.currentTeamName}`
})

const guidePoints = [
  {
    term: '需求',
    desc: '管理项目需求条目（编号、标题、描述、状态与负责人），可作为设计文档的关联依据。',
  },
  {
    term: '设计文档',
    desc: '使用 Markdown 编写，支持分栏编辑/预览、保存新版本与回滚；预览安全渲染，不执行原始 HTML。版本按最新版本号倒序列出，回滚会生成新版本而不删除历史。',
  },
  {
    term: '代码库',
    desc: '代码库归属于项目，承载 HQL 脚本、表元数据与数据样例、作业 DAG。复制会复制脚本（含当前版本）、表元数据与作业 DAG，不复制样例与运行记录。',
  },
  {
    term: '权限与删除',
    desc: '新建/编辑需要 DEVELOPER 及以上角色。软删除仅限空代码库，30 天内可按 ID 恢复（列表不返回已删除代码库，需手动输入 ID）；强制删除仅 OWNER 可操作，只物理删除平台记录，不会删除 Hive 上的库表数据。',
  },
]

onMounted(async () => {
  await loadAll()
})

async function loadAll(): Promise<void> {
  if (!Number.isInteger(projectId.value) || projectId.value <= 0 || !teamId.value) {
    loadError.value = '无效的项目 ID'
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    const [proj, reqs, conns, projs] = await Promise.all([
      projectApi.getProject(teamId.value, projectId.value),
      projectApi.listRequirements(teamId.value, projectId.value).catch(() => [] as Requirement[]),
      connectionApi.listConnections(teamId.value).catch(() => [] as ConnectionView[]),
      projectApi.listProjects(teamId.value).catch(() => [] as Project[]),
    ])
    project.value = proj
    requirements.value = reqs
    connections.value = conns
    projects.value = projs
  } catch (error) {
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

async function reloadRequirements(): Promise<void> {
  reqLoading.value = true
  try {
    requirements.value = await projectApi.listRequirements(teamId.value, projectId.value)
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    reqLoading.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="breadcrumb">
          <el-link :underline="false" @click="router.push('/projects')">项目</el-link>
          <span>/</span>
          <span>项目详情</span>
        </div>
        <div class="page-eyebrow" style="margin-top: 6px">03 / 研发资产 · PROJECT</div>
        <h1 class="page-title">
          {{ project?.name ?? '项目详情' }}
          <span v-if="project" class="title-sub">{{ project.code }}</span>
        </h1>
      </div>
      <div class="page-actions">
        <el-button @click="loadAll">刷新</el-button>
        <el-button @click="router.push('/projects')">返回项目列表</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="loadError" class="hint-box danger">
      {{ loadError }}
      <el-button link type="primary" @click="loadAll">重试</el-button>
    </div>

    <div v-loading="loading" class="panel" style="padding-bottom: 8px">
      <el-tabs v-model="activeTab">
        <el-tab-pane name="requirements">
          <template #label>需求（{{ requirements.length }}）</template>
        </el-tab-pane>
        <el-tab-pane name="docs">
          <template #label>设计文档</template>
        </el-tab-pane>
        <el-tab-pane name="repos">
          <template #label>代码库</template>
        </el-tab-pane>
      </el-tabs>

      <template v-if="project">
        <RequirementPanel
          v-if="activeTab === 'requirements'"
          :team-id="teamId"
          :project-id="projectId"
          :can-edit="canEdit"
          :requirements="requirements"
          :loading="reqLoading"
          @refresh="reloadRequirements"
        />
        <DesignDocPanel
          v-if="activeTab === 'docs'"
          :key="`docs-${projectId}`"
          :team-id="teamId"
          :project-id="projectId"
          :can-edit="canEdit"
          :requirements="requirements"
        />
        <RepositoryPanel
          v-if="activeTab === 'repos'"
          :key="`repos-${projectId}`"
          :team-id="teamId"
          :project-id="projectId"
          :can-edit="canEdit"
          :can-force="canForce"
          :connections="connections"
          :projects="projects"
        />
      </template>
      <el-empty v-else-if="!loading" description="无法加载项目信息" />
    </div>
  </div>
</template>
