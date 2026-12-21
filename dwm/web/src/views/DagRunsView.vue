<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { Repository } from '@/types/api'
import StatusTag from '@/components/StatusTag.vue'
import PageGuide from '@/components/PageGuide.vue'
import { useTeamStore } from '@/stores/team'
import { useDagStore } from '@/stores/dag'
import * as projectApi from '@/api/projects'
import * as repoApi from '@/api/repositories'
import { describeError } from '@/utils/http'
import { failurePolicyLabel, rerunModeLabel } from '@/utils/labels'
import { formatDurationMs, durationBetween, formatTime, formatTimeShort, isActiveRunStatus } from '@/utils/format'

interface RepoOption extends Repository {
  projectName: string
}

const route = useRoute()
const router = useRouter()
const teamStore = useTeamStore()
const dagStore = useDagStore()

const teamId = computed(() => teamStore.currentTeamId ?? 0)

const STATUS_OPTIONS = [
  { value: '', label: '全部状态' },
  { value: 'QUEUED', label: '排队中 QUEUED' },
  { value: 'RUNNING', label: '运行中 RUNNING' },
  { value: 'PAUSED', label: '已暂停 PAUSED' },
  { value: 'SUCCESS', label: '成功 SUCCESS' },
  { value: 'PARTIAL_SUCCESS', label: '部分成功 PARTIAL_SUCCESS' },
  { value: 'FAILED', label: '失败 FAILED' },
  { value: 'CANCELLED', label: '已取消 CANCELLED' },
  { value: 'INTERRUPTED', label: '已中断 INTERRUPTED' },
]

const repos = ref<RepoOption[]>([])
const autoRefresh = ref(true)
const errorText = ref('')
const nowMs = ref(Date.now())
const statusFilter = ref('')
const repositoryFilter = ref<number | 'all'>('all')
const initialDagId = Number(route.query.dagId)
const dagIdFilter = ref<number | null>(Number.isInteger(initialDagId) && initialDagId > 0 ? initialDagId : null)
let refreshTimer: number | undefined
let clockTimer: number | undefined

const runs = computed(() => dagStore.runs)
const loading = computed(() => dagStore.runsLoading)
const lastLoadedText = computed(() =>
  dagStore.runsLastLoadedAt ? formatTimeShort(new Date(dagStore.runsLastLoadedAt).toISOString()) : '—',
)
const hasActive = computed(() => runs.value.some((run) => isActiveRunStatus(run.status)))

const guideLead = computed(
  () =>
    `当前团队：${teamStore.currentTeamName}。每次触发或重跑作业 DAG 都会生成一条 DAG 运行记录，按触发时的定义快照执行。`,
)

const guidePoints = [
  {
    term: '状态说明',
    desc: 'PAUSED 仅在 PAUSE_ON_FAILURE 策略下出现（不是终态，等待重试/跳过/取消）；PARTIAL_SUCCESS 表示 CONTINUE_ON_FAILURE 策略下有节点失败但其余分支已完成，与 SUCCESS（全部成功）不同。',
  },
  {
    term: '过滤与刷新',
    desc: '可按状态、代码库或 DAG ID 过滤；开启自动刷新后每 4 秒刷新一次（仅页面可见时），活跃运行实时更新耗时。',
  },
  {
    term: '触发与重跑',
    desc: '每次触发或重跑都会生成新的运行记录；同一 DAG 同时只允许一个活跃运行，重跑不改变原运行记录。',
  },
]

onMounted(async () => {
  dagStore.reset()
  dagStore.filters.status = null
  dagStore.filters.repositoryId = null
  dagStore.filters.dagId = dagIdFilter.value
  await Promise.all([reload(), loadRepos()])
  refreshTimer = window.setInterval(() => {
    if (autoRefresh.value && document.visibilityState === 'visible') void silentReload()
  }, 4000)
  clockTimer = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 1000)
})

onBeforeUnmount(() => {
  if (refreshTimer) window.clearInterval(refreshTimer)
  if (clockTimer) window.clearInterval(clockTimer)
})

async function loadRepos(): Promise<void> {
  if (!teamId.value) return
  try {
    const projects = await projectApi.listProjects(teamId.value)
    const lists = await Promise.all(
      projects.map((project) =>
        repoApi
          .listRepositories(teamId.value, project.id)
          .then((list) => list.map((repo) => ({ ...repo, projectName: project.name })))
          .catch(() => [] as RepoOption[]),
      ),
    )
    repos.value = lists.flat()
  } catch {
    repos.value = []
  }
}

function syncFilters(): void {
  dagStore.filters.status = statusFilter.value || null
  dagStore.filters.repositoryId = repositoryFilter.value === 'all' ? null : repositoryFilter.value
  dagStore.filters.dagId = dagIdFilter.value
}

async function reload(): Promise<void> {
  if (!teamId.value) return
  syncFilters()
  errorText.value = ''
  try {
    await dagStore.fetchRuns(teamId.value)
  } catch (error) {
    errorText.value = describeError(error)
  }
}

async function silentReload(): Promise<void> {
  if (!teamId.value) return
  try {
    await dagStore.fetchRuns(teamId.value)
    errorText.value = ''
  } catch {
    // 自动轮询失败不打断页面
  }
}

watch([statusFilter, repositoryFilter], () => {
  void reload()
})

watch(dagIdFilter, (value) => {
  if (value === null) {
    const query = { ...route.query }
    delete query.dagId
    void router.replace({ path: '/dag-runs', query })
  }
  void reload()
})

function clearDagFilter(): void {
  dagIdFilter.value = null
}

function duration(runId: number): string {
  const run = runs.value.find((item) => item.id === runId)
  if (!run?.startedAt) return '—'
  const end = run.finishedAt ?? (isActiveRunStatus(run.status) ? new Date(nowMs.value).toISOString() : null)
  const ms = durationBetween(run.startedAt, end, nowMs.value)
  return ms === null ? '—' : formatDurationMs(ms)
}

function openRun(runId: number): void {
  void router.push(`/dag-runs/${runId}`)
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="page-eyebrow">04 / 作业 DAG · RUNS</div>
        <h1 class="page-title">DAG 运行</h1>
      </div>
      <div class="page-actions">
        <el-button type="primary" plain @click="router.push('/dags')">作业 DAG 定义</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div class="panel">
      <div class="toolbar" style="margin-bottom: 12px">
        <span class="muted" style="font-size: 12.5px">状态</span>
        <el-select v-model="statusFilter" style="width: 190px" size="small">
          <el-option v-for="opt in STATUS_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
        </el-select>
        <span class="muted" style="font-size: 12.5px">代码库</span>
        <el-select v-model="repositoryFilter" style="width: 220px" size="small">
          <el-option label="全部代码库" value="all" />
          <el-option v-for="repo in repos" :key="repo.id" :label="`${repo.projectName} / ${repo.name}`" :value="repo.id" />
        </el-select>
        <el-tag v-if="dagIdFilter !== null" closable type="primary" effect="plain" size="small" @close="clearDagFilter">
          仅显示 DAG #{{ dagIdFilter }} 的运行
        </el-tag>
        <el-button size="small" :loading="loading" @click="reload">立即刷新</el-button>
        <el-switch v-model="autoRefresh" size="small" active-text="自动刷新（4 秒）" />
        <span class="muted" style="font-size: 12px">最近刷新：{{ lastLoadedText }}</span>
        <span v-if="hasActive" class="active-tip">存在活跃运行</span>
        <span class="spacer" />
        <span class="muted" style="font-size: 12px">共 {{ runs.length }} 条</span>
      </div>

      <div v-if="errorText" class="hint-box danger" style="margin-bottom: 10px">
        {{ errorText }}
        <el-button link type="primary" @click="reload">重试</el-button>
      </div>

      <el-table
        v-loading="loading"
        :data="runs"
        border
        size="small"
        :empty-text="'暂无 DAG 运行记录；到「作业 DAG 定义」页触发一次运行即可在这里查看'"
      >
        <el-table-column label="运行" width="86">
          <template #default="scope">
            <el-link type="primary" :underline="false" class="mono" style="font-weight: 700" @click="openRun(scope.row.id)">
              #{{ scope.row.id }}
            </el-link>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="116">
          <template #default="scope">
            <StatusTag :status="scope.row.status" kind="run" size="small" />
          </template>
        </el-table-column>
        <el-table-column label="DAG / 版本" width="120">
          <template #default="scope">
            <div>DAG #{{ scope.row.dagId }}</div>
            <div class="muted" style="font-size: 11.5px">v{{ scope.row.dagVersion }}</div>
          </template>
        </el-table-column>
        <el-table-column label="失败策略" min-width="190">
          <template #default="scope">{{ failurePolicyLabel(scope.row.failurePolicy) }}</template>
        </el-table-column>
        <el-table-column label="触发 / 重跑" min-width="170">
          <template #default="scope">
            <div>触发人 ID：{{ scope.row.triggeredBy ?? '—' }}</div>
            <div v-if="scope.row.rerunOf" class="rerun-info">
              <el-link type="primary" :underline="false" @click="openRun(scope.row.rerunOf)">
                重跑自 #{{ scope.row.rerunOf }}
              </el-link>
              <span class="muted"> · {{ rerunModeLabel(scope.row.rerunMode) }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="100">
          <template #default="scope">{{ duration(scope.row.id) }}</template>
        </el-table-column>
        <el-table-column label="开始 / 结束（本地时间）" width="160">
          <template #default="scope">
            <div>{{ formatTime(scope.row.startedAt) }}</div>
            <div class="muted">{{ formatTime(scope.row.finishedAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="scope">
            <el-button size="small" type="primary" plain @click="openRun(scope.row.id)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.active-tip {
  font-family: var(--dwm-font-mono);
  font-size: 11px;
  font-weight: 700;
  color: #2c4a7a;
  background: #e9eef6;
  border: 1px solid #bccce4;
  border-radius: 3px;
  padding: 1px 8px;
}

.rerun-info {
  font-size: 12px;
  margin-top: 2px;
}
</style>
