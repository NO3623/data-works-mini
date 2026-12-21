<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { ConnectionView, Project, Repository } from '@/types/api'
import * as projectApi from '@/api/projects'
import * as repoApi from '@/api/repositories'
import * as connectionApi from '@/api/connections'
import DagDefinitionList from '@/components/DagDefinitionList.vue'
import PageGuide from '@/components/PageGuide.vue'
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

const guideLead = computed(
  () =>
    `当前团队：${teamStore.currentTeamName}。作业 DAG 归属于代码库；节点通过依赖边组成执行前依赖关系，在单次 DAG 运行内按依赖顺序执行，仅支持手动触发运行。`,
)

const guidePoints = [
  {
    term: '节点定义',
    desc: '节点可引用当前团队代码库中的 HQL 脚本或内联 SQL，每个节点必须指定执行连接；写入语句默认按 WRITE 分类，受全局写锁与幂等性要求约束。',
  },
  {
    term: '失败策略',
    desc: 'STOP_ON_FAILURE 失败即停止并跳过下游；CONTINUE_ON_FAILURE 失败后继续其他分支（可能得到「部分成功」）；PAUSE_ON_FAILURE 失败后暂停，等待人工重试或跳过节点。',
  },
  {
    term: '版本快照',
    desc: '保存会整体替换节点与依赖并递增 DAG 版本；已有运行按触发时的定义快照执行，不受后续编辑影响。',
  },
  {
    term: '触发运行',
    desc: '触发后可查看拓扑图、时间线、重跑与节点级操作；同一 DAG 同时只允许一个活跃运行。',
  },
]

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
      <div class="page-heading">
        <div class="page-eyebrow">04 / 作业 DAG · DEFINITIONS</div>
        <h1 class="page-title">作业 DAG 定义</h1>
      </div>
      <div class="page-actions">
        <el-button type="primary" plain @click="router.push('/dag-runs')">查看 DAG 运行</el-button>
        <el-button :loading="loading" @click="initialize">刷新</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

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
