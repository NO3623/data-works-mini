<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { TaskView } from '@/types/api'
import StatusTag from '@/components/StatusTag.vue'
import PageGuide from '@/components/PageGuide.vue'
import { useTeamStore } from '@/stores/team'
import { useExecutionStore } from '@/stores/execution'
import * as executionApi from '@/api/execution'
import { describeError } from '@/utils/http'
import { errorCodeLabel, taskTypeLabel, waitReasonLabel } from '@/utils/labels'
import { durationBetween, formatDurationMs, formatTime, formatTimeShort, isActiveTaskStatus } from '@/utils/format'

const router = useRouter()
const teamStore = useTeamStore()
const executionStore = useExecutionStore()

const teamId = computed(() => teamStore.currentTeamId ?? 0)
const canRun = computed(() => teamStore.can('DEVELOPER'))

const STATUS_OPTIONS = [
  { value: '', label: '全部状态' },
  { value: 'QUEUED', label: '排队中 QUEUED' },
  { value: 'WAITING', label: '等待中 WAITING' },
  { value: 'RUNNING', label: '运行中 RUNNING' },
  { value: 'SUCCESS', label: '成功 SUCCESS' },
  { value: 'FAILED', label: '失败 FAILED' },
  { value: 'TIMEOUT', label: '超时 TIMEOUT' },
  { value: 'CANCELLED', label: '已取消 CANCELLED' },
  { value: 'INTERRUPTED', label: '已中断 INTERRUPTED' },
]

const autoRefresh = ref(true)
const nowMs = ref(Date.now())
const errorText = ref('')
const cancellingId = ref<number | null>(null)
let refreshTimer: number | undefined
let clockTimer: number | undefined

const tasks = computed(() => executionStore.tasks)
const loading = computed(() => executionStore.loading)
const statusFilter = computed({
  get: () => executionStore.statusFilter,
  set: (value: string) => {
    executionStore.statusFilter = value
    void reload()
  },
})

const hasActive = computed(() => tasks.value.some((task) => isActiveTaskStatus(task.status)))
const lastLoadedText = computed(() =>
  executionStore.lastLoadedAt ? formatTimeShort(new Date(executionStore.lastLoadedAt).toISOString()) : '—',
)

const guideLead = computed(
  () =>
    `当前团队：${teamStore.currentTeamName}。展示手动提交与采样任务；作业 DAG 节点任务可在对应 DAG 运行详情或任务详情中查看。`,
)

const guidePoints = [
  {
    term: '自动刷新',
    desc: '开启后每 4 秒刷新一次（仅在页面可见时）；运行中任务的耗时每秒更新。',
  },
  {
    term: '等待原因',
    desc: '排队/等待原因包括：全局槽位、团队配额、团队已暂停、代码库配额、DAG 并行配额、等待锁、堆压力保护（仅拦截 READ 派发）。',
  },
  {
    term: '取消任务',
    desc: '排队中的任务会被直接取消；运行中的任务会请求中断当前查询；正在运行的 WRITE 任务取消后写入可能不完整，请校验目标表。',
  },
]

onMounted(async () => {
  await reload()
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

async function reload(): Promise<void> {
  if (!teamId.value) return
  errorText.value = ''
  try {
    await executionStore.fetchTasks(teamId.value)
  } catch (error) {
    errorText.value = describeError(error)
  }
}

async function silentReload(): Promise<void> {
  if (!teamId.value) return
  try {
    await executionStore.fetchTasks(teamId.value)
    errorText.value = ''
  } catch {
    // 自动轮询失败不打断页面，保留上次数据
  }
}

function waitDuration(task: TaskView): string {
  if (!isActiveTaskStatus(task.status) || !task.waitSince) return '—'
  const ms = durationBetween(task.waitSince, null, nowMs.value)
  return ms === null ? '—' : formatDurationMs(ms)
}

function elapsed(task: TaskView): string {
  if (!task.startedAt) return '—'
  const end = task.finishedAt ?? (isActiveTaskStatus(task.status) ? new Date(nowMs.value).toISOString() : null)
  const ms = durationBetween(task.startedAt, end, nowMs.value)
  return ms === null ? '—' : formatDurationMs(ms)
}

async function cancel(task: TaskView): Promise<void> {
  const isWrite = (task.taskType || '').toUpperCase() === 'WRITE'
  const running = (task.status || '').toUpperCase() === 'RUNNING'
  try {
    await ElMessageBox.confirm(
      `确认取消任务 #${task.id}？` +
        (isWrite && running
          ? '该任务为正在运行的写任务（WRITE）：取消后写入可能不完整，请校验目标表。'
          : '排队中的任务会被直接取消；运行中的任务会请求中断当前查询。'),
      '取消执行任务',
      { confirmButtonText: '确认取消', cancelButtonText: '再想想', type: 'warning' },
    )
  } catch {
    return
  }
  cancellingId.value = task.id
  try {
    const updated = await executionApi.cancelExecution(teamId.value, task.id)
    if ((updated.status || '').toUpperCase() === 'CANCELLED') {
      if (isWrite && running) {
        ElMessage.warning(`任务 #${task.id} 已取消：写入可能不完整，请校验目标表`)
      } else {
        ElMessage.success(`任务 #${task.id} 已取消`)
      }
    } else {
      ElMessage.info(`任务 #${task.id} 当前状态：${updated.status}（可能已结束，无需取消）`)
    }
    await reload()
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    cancellingId.value = null
  }
}

function openDetail(task: TaskView): void {
  void router.push(`/executions/${task.id}`)
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="page-eyebrow">03 / 研发资产 · EXECUTIONS</div>
        <h1 class="page-title">执行历史</h1>
      </div>
      <div class="page-actions">
        <el-button @click="router.push('/sql')" type="primary">打开 HQL 执行页</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div class="panel">
      <div class="toolbar" style="margin-bottom: 12px">
        <span class="muted" style="font-size: 12.5px">状态过滤</span>
        <el-select v-model="statusFilter" style="width: 190px" size="small">
          <el-option v-for="opt in STATUS_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
        </el-select>
        <el-button size="small" :loading="loading" @click="reload">立即刷新</el-button>
        <el-switch v-model="autoRefresh" size="small" active-text="自动刷新（4 秒）" />
        <span class="muted" style="font-size: 12px">最近刷新：{{ lastLoadedText }}</span>
        <span v-if="hasActive" class="active-tip">存在排队/运行中的任务</span>
        <span class="spacer" />
        <span class="muted" style="font-size: 12px">共 {{ tasks.length }} 条</span>
      </div>

      <div v-if="errorText" class="hint-box danger" style="margin-bottom: 10px">
        {{ errorText }}
        <el-button link type="primary" @click="reload">重试</el-button>
      </div>

      <el-table v-loading="loading" :data="tasks" border size="small" :empty-text="statusFilter ? '该状态下暂无执行任务' : '暂无执行任务，点击右上角「打开 HQL 执行页」提交第一条 HQL'">
        <el-table-column label="任务" width="86">
          <template #default="scope">
            <el-link type="primary" :underline="false" class="mono" style="font-weight: 700" @click="openDetail(scope.row)">
              #{{ scope.row.id }}
            </el-link>
          </template>
        </el-table-column>
        <el-table-column label="类型" width="112">
          <template #default="scope">
            <el-tag :type="String(scope.row.taskType).toUpperCase() === 'WRITE' ? 'warning' : 'primary'" size="small" effect="plain">
              {{ taskTypeLabel(scope.row.taskType) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="104">
          <template #default="scope">
            <StatusTag :status="scope.row.status" kind="task" size="small" />
          </template>
        </el-table-column>
        <el-table-column label="排队/等待原因" min-width="180">
          <template #default="scope">
            <template v-if="scope.row.waitReason">
              <div class="wait-reason">{{ waitReasonLabel(scope.row.waitReason) }}</div>
              <div class="muted" style="font-size: 11.5px">
                自 {{ formatTime(scope.row.waitSince) }} 起，已等待 {{ waitDuration(scope.row) }}
              </div>
            </template>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="耗时" width="100">
          <template #default="scope">{{ elapsed(scope.row) }}</template>
        </el-table-column>
        <el-table-column label="创建时间" width="150">
          <template #default="scope">{{ formatTime(scope.row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="开始 / 结束" width="150">
          <template #default="scope">
            <div>{{ formatTime(scope.row.startedAt) }}</div>
            <div class="muted">{{ formatTime(scope.row.finishedAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="错误码 / 消息" min-width="220">
          <template #default="scope">
            <template v-if="scope.row.errorCode || scope.row.errorMessage">
              <div class="error-code">{{ errorCodeLabel(scope.row.errorCode) }}</div>
              <div class="error-msg">{{ scope.row.errorMessage }}</div>
            </template>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="来源" width="120">
          <template #default="scope">
            <el-link
              v-if="scope.row.dagRunId"
              type="primary"
              :underline="false"
              @click="router.push(`/dag-runs/${scope.row.dagRunId}`)"
            >
              DAG 运行 #{{ scope.row.dagRunId }}
            </el-link>
            <span v-else class="muted">手动 / 采样</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="scope">
            <div class="table-actions">
              <el-button size="small" @click="openDetail(scope.row)">详情</el-button>
              <el-button
                v-if="canRun && ['QUEUED', 'WAITING', 'RUNNING'].includes(String(scope.row.status).toUpperCase())"
                size="small"
                type="danger"
                plain
                :loading="cancellingId === scope.row.id"
                @click="cancel(scope.row)"
              >
                取消
              </el-button>
            </div>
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

.wait-reason {
  font-weight: 600;
  color: #a63c12;
  font-size: 12.5px;
}

.error-code {
  font-size: 12px;
  font-weight: 600;
  color: #a3221a;
}

.error-msg {
  font-size: 12px;
  color: var(--dwm-text-secondary);
  white-space: normal;
  word-break: break-word;
}
</style>
