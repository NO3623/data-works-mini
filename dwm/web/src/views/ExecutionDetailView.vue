<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { ResultView, TaskView } from '@/types/api'
import StatusTag from '@/components/StatusTag.vue'
import ResultTable from '@/components/ResultTable.vue'
import PageGuide from '@/components/PageGuide.vue'
import * as executionApi from '@/api/execution'
import { useTeamStore } from '@/stores/team'
import { describeError } from '@/utils/http'
import { errorCodeLabel, taskTypeLabel, waitReasonLabel } from '@/utils/labels'
import {
  durationBetween,
  formatDurationMs,
  formatTime,
  isActiveTaskStatus,
  isTerminalTaskStatus,
} from '@/utils/format'

const route = useRoute()
const router = useRouter()
const teamStore = useTeamStore()

const teamId = computed(() => teamStore.currentTeamId ?? 0)
const taskId = computed(() => Number(route.params.taskId))
const canRun = computed(() => teamStore.can('DEVELOPER'))

const task = ref<TaskView | null>(null)
const loading = ref(false)
const errorText = ref('')
const result = ref<ResultView | null>(null)
const resultLoading = ref(false)
const resultError = ref('')
const resultLoaded = ref(false)
const nowMs = ref(Date.now())
const cancelling = ref(false)

let pollTimer: number | undefined
let clockTimer: number | undefined

const isWrite = computed(() => (task.value?.taskType ?? '').toUpperCase() === 'WRITE')
const status = computed(() => (task.value?.status ?? '').toUpperCase())
const isActive = computed(() => isActiveTaskStatus(status.value))
const isTerminal = computed(() => isTerminalTaskStatus(status.value))
const writeIncompleteHint = computed(() => isWrite.value && ['CANCELLED', 'TIMEOUT', 'INTERRUPTED', 'FAILED'].includes(status.value))
const elapsedText = computed(() => {
  if (!task.value?.startedAt) return '—'
  const end = task.value.finishedAt ?? (isActive.value ? new Date(nowMs.value).toISOString() : null)
  const ms = durationBetween(task.value.startedAt, end, nowMs.value)
  return ms === null ? '—' : formatDurationMs(ms)
})
const waitDurationText = computed(() => {
  if (!task.value?.waitSince) return '—'
  const end = task.value.finishedAt ?? (isActive.value ? new Date(nowMs.value).toISOString() : null)
  const ms = durationBetween(task.value.waitSince, end, nowMs.value)
  return ms === null ? '—' : formatDurationMs(ms)
})
const queuedDurationText = computed(() => {
  if (!task.value?.createdAt) return '—'
  const end = task.value.startedAt ?? task.value.finishedAt ?? (isActive.value ? new Date(nowMs.value).toISOString() : null)
  const ms = durationBetween(task.value.createdAt, end, nowMs.value)
  return ms === null ? '—' : formatDurationMs(ms)
})

const guideLead = computed(
  () => `当前团队：${teamStore.currentTeamName}。详情页在任务排队/运行期间每 2 秒自动刷新。`,
)

const guidePoints = [
  {
    term: '结果预览',
    desc: '预览上限由平台配置（默认 500 行 / 1 MB）；超出时显示「结果已截断」；不提供 CSV 导出。写入任务不返回结果集，可到目标表校验写入结果。',
  },
  {
    term: '写入未完成',
    desc: '写任务被取消、超时或未正常结束时提示「写入可能不完整，请校验目标表」；追加类写入（INSERT INTO）请先检查重复数据，覆盖类写入建议重跑覆盖并核对行数、分区与抽样。',
  },
  {
    term: '耗时与状态',
    desc: '执行耗时、等待与排队时长每秒刷新；任务类型 READ 只读 / WRITE 写入（含 DDL）；自动重试上限由平台配置，尝试次数见指标卡。',
  },
]

onMounted(async () => {
  await loadTask()
  pollTimer = window.setInterval(() => {
    if (task.value && isActiveTaskStatus(task.value.status) && document.visibilityState === 'visible') {
      void loadTask(true)
    }
  }, 2000)
  clockTimer = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 1000)
})

onBeforeUnmount(() => {
  if (pollTimer) window.clearInterval(pollTimer)
  if (clockTimer) window.clearInterval(clockTimer)
})

async function loadTask(silent = false): Promise<void> {
  if (!teamId.value || !Number.isInteger(taskId.value) || taskId.value <= 0) {
    errorText.value = '无效的任务 ID'
    return
  }
  if (!silent) loading.value = true
  try {
    const data = await executionApi.getExecution(teamId.value, taskId.value)
    task.value = data
    if (!silent) errorText.value = ''
    if ((data.status || '').toUpperCase() === 'SUCCESS' && !resultLoaded.value) {
      await loadResult()
    }
  } catch (error) {
    if (!silent) errorText.value = describeError(error)
  } finally {
    if (!silent) loading.value = false
  }
}

async function loadResult(): Promise<void> {
  if (!teamId.value || !task.value) return
  resultLoading.value = true
  resultError.value = ''
  try {
    result.value = await executionApi.getExecutionResult(teamId.value, task.value.id)
    resultLoaded.value = true
  } catch (error) {
    resultError.value = describeError(error)
  } finally {
    resultLoading.value = false
  }
}

async function cancel(): Promise<void> {
  if (!task.value) return
  const running = status.value === 'RUNNING'
  const writeRunning = running && isWrite.value
  try {
    await ElMessageBox.confirm(
      `确认取消任务 #${task.value.id}？` +
        (writeRunning
          ? '该任务为正在运行的写任务（WRITE）：取消后写入可能不完整，请校验目标表。'
          : '排队中的任务会被直接取消；运行中的任务会请求中断当前查询。'),
      '取消执行任务',
      { confirmButtonText: '确认取消', cancelButtonText: '再想想', type: 'warning' },
    )
  } catch {
    return
  }
  cancelling.value = true
  try {
    const updated = await executionApi.cancelExecution(teamId.value, task.value.id)
    task.value = updated
    if ((updated.status || '').toUpperCase() === 'CANCELLED') {
      if (writeRunning) ElMessage.warning('任务已取消：写入可能不完整，请校验目标表')
      else ElMessage.success('任务已取消')
    } else {
      ElMessage.info(`任务当前状态：${updated.status}（可能已结束，无需取消）`)
    }
    await loadTask(true)
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    cancelling.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="breadcrumb">
          <el-link :underline="false" @click="router.push('/executions')">执行历史</el-link>
          <span>/</span>
          <span>任务 #{{ taskId }}</span>
        </div>
        <div class="page-eyebrow" style="margin-top: 6px">03 / 研发资产 · EXECUTION DETAIL</div>
        <h1 class="page-title">
          执行任务 #{{ taskId }}
          <StatusTag v-if="task" :status="task.status" kind="task" />
          <span v-if="task" class="status-extra">{{ taskTypeLabel(task.taskType) }}</span>
        </h1>
      </div>
      <div class="page-actions">
        <el-button :loading="loading" @click="loadTask()">刷新</el-button>
        <el-button v-if="task?.dagRunId" @click="router.push(`/dag-runs/${task.dagRunId}`)">查看 DAG 运行 #{{ task.dagRunId }}</el-button>
        <el-button
          v-if="task && canRun && isActive"
          type="danger"
          :loading="cancelling"
          @click="cancel"
        >
          取消任务
        </el-button>
        <el-button @click="router.push('/executions')">返回执行历史</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="errorText" class="hint-box danger">
      {{ errorText }}
      <el-button link type="primary" @click="loadTask()">重试</el-button>
    </div>

    <div v-if="task && writeIncompleteHint" class="hint-box warn write-hint">
      <strong>写入可能不完整，请校验目标表。</strong>
      <span v-if="status === 'CANCELLED'">任务已被取消：</span>
      <span v-else-if="status === 'TIMEOUT'">任务已超时：</span>
      <span v-else>任务未正常完成：</span>
      追加类写入（INSERT INTO）请先检查是否存在重复数据；覆盖类写入建议重跑覆盖，并核对行数、分区与抽样。
    </div>

    <div v-if="task && isActive && task.waitReason" class="hint-box info wait-hint">
      <strong>排队等待中：</strong>等待原因「{{ waitReasonLabel(task.waitReason) }}」，自
      {{ formatTime(task.waitSince) }} 起已等待 {{ waitDurationText }}。任务尚未开始执行，可等待自动派发或取消任务。
    </div>

    <div v-loading="loading" class="stat-grid">
      <div class="stat-card">
        <div class="label">状态</div>
        <div class="value" style="font-size: 16px; padding-top: 4px">
          <StatusTag v-if="task" :status="task.status" kind="task" />
          <span v-else>—</span>
        </div>
      </div>
      <div class="stat-card">
        <div class="label">任务类型</div>
        <div class="value" style="font-size: 17px">{{ task ? taskTypeLabel(task.taskType) : '—' }}</div>
        <div class="hint">READ 只读 / WRITE 写入（含 DDL）</div>
      </div>
      <div class="stat-card">
        <div class="label">执行耗时</div>
        <div class="value">{{ elapsedText }}</div>
        <div class="hint">开始 {{ formatTime(task?.startedAt) }}</div>
      </div>
      <div class="stat-card">
        <div class="label">排队时长</div>
        <div class="value">{{ queuedDurationText }}</div>
        <div class="hint">创建 → 开始执行</div>
      </div>
      <div class="stat-card">
        <div class="label">尝试次数（attempt）</div>
        <div class="value">{{ task?.attempt ?? '—' }}</div>
        <div class="hint">自动重试上限由平台配置</div>
      </div>
      <div class="stat-card">
        <div class="label">结束时间</div>
        <div class="value" style="font-size: 15px; padding-top: 5px">{{ formatTime(task?.finishedAt) }}</div>
      </div>
    </div>

    <div v-if="task" class="split-2">
      <div class="panel">
        <div class="panel-title">任务信息</div>
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="任务 ID">{{ task.id }}</el-descriptions-item>
          <el-descriptions-item label="团队 ID">{{ task.teamId }}</el-descriptions-item>
          <el-descriptions-item label="代码库 ID">{{ task.repositoryId ?? '—（采样/无代码库）' }}</el-descriptions-item>
          <el-descriptions-item label="连接 ID">{{ task.connectionId ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="创建时间">{{ formatTime(task.createdAt) }}</el-descriptions-item>
          <el-descriptions-item label="开始时间">{{ formatTime(task.startedAt) }}</el-descriptions-item>
          <el-descriptions-item label="结束时间">{{ formatTime(task.finishedAt) }}</el-descriptions-item>
          <el-descriptions-item label="排队序号 queueSeq">{{ task.queueSeq ?? '—' }}</el-descriptions-item>
          <el-descriptions-item label="SQL 解析模式">{{ task.parserMode || '—' }}</el-descriptions-item>
          <el-descriptions-item label="解析备注">{{ task.parserNote || '—' }}</el-descriptions-item>
          <el-descriptions-item label="来源键 sourceKey">{{ task.sourceKey || '—' }}</el-descriptions-item>
          <el-descriptions-item label="锁键 lockKeys">
            <span v-if="task.lockKeys && task.lockKeys.length > 0" class="mono">{{ task.lockKeys.join(', ') }}</span>
            <span v-else class="muted">—</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="task.dagRunId" label="关联 DAG">
            <el-link type="primary" :underline="false" @click="router.push(`/dag-runs/${task.dagRunId}`)">
              DAG 运行 #{{ task.dagRunId }}（节点 #{{ task.dagNodeId ?? '—' }}）
            </el-link>
          </el-descriptions-item>
        </el-descriptions>
      </div>

      <div class="panel">
        <div class="panel-title">等待与错误信息</div>
        <div v-if="task.waitReason" class="info-block">
          <div class="info-label">等待原因</div>
          <div class="info-value">
            <el-tag type="warning" effect="plain">{{ waitReasonLabel(task.waitReason) }}</el-tag>
            <span class="mono muted" style="margin-left: 8px">{{ task.waitReason }}</span>
          </div>
          <div class="muted" style="font-size: 12px; margin-top: 4px">
            自 {{ formatTime(task.waitSince) }} 起算等待时长：{{ waitDurationText }}
          </div>
        </div>

        <div v-if="task.errorCode || task.errorMessage" class="info-block error-block">
          <div class="info-label">错误码</div>
          <div class="info-value error-code">{{ errorCodeLabel(task.errorCode) }}</div>
          <div class="info-label" style="margin-top: 8px">错误消息</div>
          <div class="info-value pre-wrap">{{ task.errorMessage || '—' }}</div>
        </div>

        <div v-if="!task.errorCode && !task.errorMessage && !task.waitReason" class="muted empty-info">
          {{ task.status === 'SUCCESS' ? '任务执行成功，无错误信息。' : isActive ? '任务正在处理中，暂无错误信息。' : '无错误信息。' }}
        </div>
      </div>
    </div>

    <div v-if="task" class="panel">
      <div class="panel-title">
        <span>执行结果预览</span>
        <div class="toolbar">
          <el-button v-if="isTerminal" size="small" :loading="resultLoading" @click="loadResult">刷新结果</el-button>
        </div>
      </div>

      <div v-if="resultError" class="hint-box danger">
        {{ resultError }}
        <el-button link type="primary" @click="loadResult">重试</el-button>
      </div>

      <template v-else-if="status === 'SUCCESS' || result">
        <ResultTable
          v-if="result"
          :columns="result.columns"
          :rows="result.rows"
          :row-count="result.rowCount"
          :truncated="result.truncated"
          :preview-truncated="result.previewTruncated"
          :row-limit="result.rowLimit"
          :byte-limit="result.byteLimit"
          :loading="resultLoading"
          :empty-text="isWrite ? '写入任务不返回结果集（可到目标表校验写入结果）' : '查询成功，但没有返回结果行'"
        />
        <el-skeleton v-else :rows="4" animated />
      </template>
      <div v-else class="hint-box info">
        <template v-if="isActive">任务尚未结束，成功完成后将展示结果表格预览。</template>
        <template v-else>任务未成功结束（当前状态：{{ task.status }}），无结果表格。请查看上方错误信息；若为写任务，写入可能不完整，请校验目标表。</template>
      </div>
    </div>
  </div>
</template>

<style scoped>
.write-hint {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.wait-hint {
  line-height: 1.7;
}

.info-block {
  padding: 10px 12px;
  border-radius: 5px;
  background: var(--dwm-panel-alt);
  border: 1px solid var(--dwm-border);
  margin-bottom: 10px;
}

.info-block:last-child {
  margin-bottom: 0;
}

.error-block {
  background: #f9e7e2;
  border-color: #ecc4ba;
}

.info-label {
  font-family: var(--dwm-font-mono);
  font-size: 10.5px;
  letter-spacing: 0.08em;
  text-transform: uppercase;
  color: var(--dwm-text-secondary);
  margin-bottom: 3px;
}

.info-value {
  font-size: 13.5px;
  font-weight: 600;
}

.error-code {
  color: #a3221a;
  word-break: break-word;
}

.empty-info {
  padding: 18px 4px;
  font-size: 13px;
}
</style>
