<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { ConnectionView, Project, Repository } from '@/types/api'
import * as projectApi from '@/api/projects'
import * as repoApi from '@/api/repositories'
import * as connectionApi from '@/api/connections'
import DagDefinitionList from '@/components/DagDefinitionList.vue'
import { useTeamStore } from '@/stores/team'
import { describeError } from '@/utils/http'

interface RepoOption extends Repository {
  projectName: string
  projectCode: string
}

const route = useRoute()
const router = useRouter()
const teamStore = useTeamStore()

const teamId = computed(() => teamStore.currentTeamId ?? 0)
const canEdit = computed(() => teamStore.can('DEVELOPER'))

const loading = ref(false)
const loadError = ref('')
const repos = ref<RepoOption[]>([])
const connections = ref<ConnectionView[]>([])
const selectedRepositoryId = ref<number | null>(null)

const selectedRepo = computed(() => repos.value.find((repo) => repo.id === selectedRepositoryId.value) ?? null)

onMounted(async () => {
  await initialize()
})

async function initialize(): Promise<void> {
  if (!teamId.value) return
  loading.value = true
  loadError.value = ''
  try {
    const [projects, connList] = await Promise.all([
      projectApi.listProjects(teamId.value),
      connectionApi.listConnections(teamId.value).catch(() => [] as ConnectionView[]),
    ])
    connections.value = connList
    const lists = await Promise.all(
      projects.map((project: Project) =>
        repoApi
          .listRepositories(teamId.value, project.id)
          .then((list) => list.map((repo) => ({ ...repo, projectName: project.name, projectCode: project.code })))
          .catch(() => [] as RepoOption[]),
      ),
    )
    repos.value = lists.flat()
    const queryRepoId = Number(route.query.repositoryId)
    if (Number.isInteger(queryRepoId) && repos.value.some((repo) => repo.id === queryRepoId)) {
      selectedRepositoryId.value = queryRepoId
    } else if (repos.value.length > 0) {
      selectedRepositoryId.value = repos.value[0].id
    } else {
      selectedRepositoryId.value = null
    }
  } catch (error) {
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">作业 DAG 定义</h1>
        <p class="page-subtitle">
          当前团队：<strong>{{ teamStore.currentTeamName }}</strong>。作业 DAG 归属于代码库；节点通过依赖边组成执行前依赖关系，在单次 DAG
          运行内按依赖顺序执行，仅支持手动触发运行。
        </p>
      </div>
      <div class="page-actions">
        <el-button type="primary" plain @click="router.push('/dag-runs')">查看 DAG 运行</el-button>
        <el-button :loading="loading" @click="initialize">刷新</el-button>
      </div>
    </div>

    <div v-if="loadError" class="hint-box danger">
      {{ loadError }}
      <el-button link type="primary" @click="initialize">重试</el-button>
    </div>

    <div class="panel">
      <div class="toolbar">
        <span class="secondary" style="font-weight: 600">选择代码库</span>
        <el-select
          v-model="selectedRepositoryId"
          filterable
          placeholder="选择代码库以管理其作业 DAG"
          style="width: 360px"
          :loading="loading"
        >
          <el-option
            v-for="repo in repos"
            :key="repo.id"
            :label="`${repo.projectName} / ${repo.name}`"
            :value="repo.id"
          />
        </el-select>
        <span v-if="selectedRepo" class="muted" style="font-size: 12px">
          代码库 ID {{ selectedRepo.id }} · 项目 {{ selectedRepo.projectName }}（{{ selectedRepo.projectCode }}）
        </span>
      </div>
    </div>

    <div v-if="!loading && repos.length === 0" class="hint-box info">
      当前团队还没有代码库。请先到「项目」页创建项目及代码库，再回到这里编排作业 DAG。
      <el-button link type="primary" @click="router.push('/projects')">前往项目</el-button>
    </div>

    <DagDefinitionList
      v-if="selectedRepo"
      :key="`dag-list-${selectedRepo.id}`"
      :team-id="teamId"
      :project-id="selectedRepo.projectId"
      :repository-id="selectedRepo.id"
      :can-edit="canEdit"
      :connections="connections"
    />
  </div>
</template>
