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
      <div>
        <div class="muted" style="font-size: 12px; margin-bottom: 4px">
          <el-link :underline="false" @click="router.push('/projects')">项目</el-link>
          <span> / </span>
          <span>项目详情</span>
        </div>
        <h1 class="page-title">
          {{ project?.name ?? '项目详情' }}
          <span v-if="project" class="mono muted" style="font-size: 13px; font-weight: 400; margin-left: 8px">{{ project.code }}</span>
        </h1>
        <p class="page-subtitle">
          {{ project?.description || '暂无项目描述' }}
          <span v-if="project" class="muted"> · 负责人 ID {{ project.ownerId ?? '—' }} · 当前团队 {{ teamStore.currentTeamName }}</span>
        </p>
      </div>
      <div class="page-actions">
        <el-button @click="loadAll">刷新</el-button>
        <el-button @click="router.push('/projects')">返回项目列表</el-button>
      </div>
    </div>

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
