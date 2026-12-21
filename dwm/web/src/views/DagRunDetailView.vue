<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { GraphNodeView, RunNodeView } from '@/types/api'
import * as dagApi from '@/api/dag'
import DagGraph from '@/components/DagGraph.vue'
import DagTimeline from '@/components/DagTimeline.vue'
import StatusTag from '@/components/StatusTag.vue'
import PageGuide from '@/components/PageGuide.vue'
import { useTeamStore } from '@/stores/team'
import { useDagStore } from '@/stores/dag'
import { ApiError, describeError } from '@/utils/http'
import {
  dagNodeStatusMeta,
  dagRunStatusMeta,
  failurePolicyLabel,
  rerunModeLabel,
  skipReasonLabel,
} from '@/utils/labels'
import { durationBetween, formatDurationMs, formatTime, isActiveRunStatus } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const teamStore = useTeamStore()
const dagStore = useDagStore()

const teamId = computed(() => teamStore.currentTeamId ?? 0)
const runId = computed(() => Number(route.params.runId))
const canRun = computed(() => teamStore.can('DEVELOPER'))

const loading = ref(false)
const errorText = ref('')
const actionError = ref('')
const nowMs = ref(Date.now())
const selectedNodeId = ref<number | null>(null)
const cancellingRun = ref(false)
const nodeAction = ref<'retry' | 'skip' | 'cancel' | null>(null)
const firstLoadDone = ref(false)

const rerunVisible = ref(false)
const rerunMode = ref('FAILED_AND_DOWNSTREAM')
const rerunNodeIds = ref<number[]>([])
const rerunError = ref('')
const rerunSubmitting = ref(false)

let pollTimer: number | undefined
let clockTimer: number | undefined

const detail = computed(() => dagStore.detail)
const graph = computed(() => dagStore.graph)
const timeline = computed(() => dagStore.timeline)
const run = computed(() => detail.value?.run ?? null)
const runStatus = computed(() => (run.value?.status ?? '').toUpperCase())
const active = computed(() => isActiveRunStatus(runStatus.value))
const terminal = computed(() => ['SUCCESS', 'FAILED', 'PARTIAL_SUCCESS', 'CANCELLED', 'INTERRUPTED'].includes(runStatus.value))
const isPartial = computed(() => runStatus.value === 'PARTIAL_SUCCESS')
const runSuccess = computed(() => runStatus.value === 'SUCCESS')
const runPaused = computed(() => runStatus.value === 'PAUSED')
const policy = computed(() => (run.value?.failurePolicy ?? '').toUpperCase())
const pausePolicy = computed(() => policy.value === 'PAUSE_ON_FAILURE')

const nodes = computed<RunNodeView[]>(() => detail.value?.nodes ?? [])
const graphNodes = computed<GraphNodeView[]>(() => graph.value?.nodes ?? [])
const graphEdges = computed(() => graph.value?.edges ?? [])

const selectedNode = computed<RunNodeView | null>(() => nodes.value.find((node) => node.nodeId === selectedNodeId.value) ?? null)
const selectedGraphNode = computed<GraphNodeView | null>(
  () => graphNodes.value.find((node) => node.nodeId === selectedNodeId.value) ?? null,
)

const nodeStats = computed(() => {
  const counts: Record<string, number> = {}
  for (const node of nodes.value) {
    const key = (node.status || 'UNKNOWN').toUpperCase()
    counts[key] = (counts[key] ?? 0) + 1
  }
  const order = ['PENDING', 'BLOCKED', 'QUEUED', 'RUNNING', 'SUCCESS', 'FAILED', 'SKIPPED', 'CANCELLED', 'INTERRUPTED']
  return order.filter((key) => (counts[key] ?? 0) > 0).map((key) => ({
    key,
    label: dagNodeStatusMeta(key).label,
    count: counts[key],
  }))
})

const runDuration = computed(() => {
  if (!run.value?.startedAt) return '—'
  const end = run.value.finishedAt ?? (active.value ? new Date(nowMs.value).toISOString() : null)
  const ms = durationBetween(run.value.startedAt, end, nowMs.value)
  return ms === null ? '—' : formatDurationMs(ms)
})

const rerunModeHint = computed(() => {
  if (rerunMode.value === 'FULL') return '重跑全部节点：以原运行的定义快照创建新运行，所有节点重新执行。'
  if (rerunMode.value === 'MANUAL') return '手动选择节点：所选节点及其全部下游节点会被重跑，其余节点标记为跳过（不在重跑范围）。'
  return '失败节点及下游：重跑原运行中 FAILED / INTERRUPTED / CANCELLED 的节点及其全部下游节点。'
})

const guideLead = computed(
  () =>
    `当前团队：${teamStore.currentTeamName}。运行期间每 2 秒自动刷新拓扑与时间线；点击拓扑图节点查看错误与起止时间。`,
)

const guidePoints = [
  {
    term: '拓扑与时间线',
    desc: '拓扑图按节点状态着色，蓝色脉冲表示运行中；时间线浅色条为排队区间、状态色条为执行区间（运行中实时延伸）；点击节点或列表行可查看节点详情与操作。',
  },
  {
    term: '失败策略',
    desc: 'PAUSE_ON_FAILURE 下运行暂停（PAUSED），等待人工重试/跳过/取消；STOP_ON_FAILURE 失败即停止并跳过下游；CONTINUE_ON_FAILURE 继续其他分支，可能得到部分成功（PARTIAL_SUCCESS），不等同于全部成功。',
  },
  {
    term: '节点级操作',
    desc: 'PAUSE_ON_FAILURE 策略下可对 FAILED / INTERRUPTED 节点执行重试或跳过；PENDING / BLOCKED / QUEUED / RUNNING 节点可取消；取消运行中的写任务后写入可能不完整，请校验目标表。',
  },
  {
    term: '重跑',
    desc: '基于运行的定义快照创建新运行，不改变原运行记录；同一 DAG 同时只允许一个活跃运行；原运行为 SUCCESS 时只允许 FULL（全部节点）重跑。',
  },
]

onMounted(async () => {
  await loadDetail(false)
  pollTimer = window.setInterval(() => {
    if (document.visibilityState !== 'visible') return
    const status = (dagStore.detail?.run.status ?? '').toUpperCase()
    if (isActiveRunStatus(status)) void loadDetail(true)
  }, 2000)
  clockTimer = window.setInterval(() => {
    nowMs.value = Date.now()
  }, 1000)
})

onBeforeUnmount(() => {
  if (pollTimer) window.clearInterval(pollTimer)
  if (clockTimer) window.clearInterval(clockTimer)
})

async function loadDetail(silent: boolean): Promise<void> {
  if (!teamId.value || !Number.isInteger(runId.value) || runId.value <= 0) {
    errorText.value = '无效的运行 ID'
    return
  }
  if (!silent) loading.value = true
  try {
    await dagStore.fetchDetail(teamId.value, runId.value, silent)
    if (!silent) errorText.value = ''
    if (!firstLoadDone.value && dagStore.detail) {
      firstLoadDone.value = true
      const failed = dagStore.detail.nodes.find((node) => (node.status || '').toUpperCase() === 'FAILED')
      if (failed) selectedNodeId.value = failed.nodeId
    }
  } catch (error) {
    if (!silent) errorText.value = describeError(error)
  } finally {
    if (!silent) loading.value = false
  }
}

function selectNode(nodeId: number): void {
  selectedNodeId.value = nodeId
  actionError.value = ''
}

function canRetryNode(node: RunNodeView): boolean {
  const status = (node.status || '').toUpperCase()
  return !terminal.value && pausePolicy.value && (status === 'FAILED' || status === 'INTERRUPTED')
}

function canSkipNode(node: RunNodeView): boolean {
  const status = (node.status || '').toUpperCase()
  return !terminal.value && pausePolicy.value && (status === 'FAILED' || status === 'INTERRUPTED')
}

function canCancelNode(node: RunNodeView): boolean {
  const status = (node.status || '').toUpperCase()
  return !terminal.value && ['PENDING', 'BLOCKED', 'QUEUED', 'RUNNING'].includes(status)
}

async function cancelRun(): Promise<void> {
  if (!run.value) return
  try {
    await ElMessageBox.confirm(
      '确认取消整次 DAG 运行？运行中的节点将请求取消（写任务取消后写入可能不完整，请校验目标表），排队中的节点直接取消，未开始的节点标记为跳过。',
      '取消 DAG 运行',
      { confirmButtonText: '确认取消整图', cancelButtonText: '再想想', type: 'warning' },
    )
  } catch {
    return
  }
  cancellingRun.value = true
  actionError.value = ''
  try {
    const updated = await dagApi.cancelDagRun(teamId.value, runId.value)
    ElMessage.success(`已请求取消，当前运行状态：${dagRunStatusMeta(updated.status).label}`)
    await loadDetail(true)
  } catch (error) {
    actionError.value = describeError(error)
    ElMessage.error(describeError(error))
  } finally {
    cancellingRun.value = false
  }
}

async function handleNodeAction(node: RunNodeView, action: 'retry' | 'skip' | 'cancel'): Promise<void> {
  const labels: Record<string, string> = { retry: '重试', skip: '跳过', cancel: '取消' }
  const tips: Record<string, string> = {
    retry: `确认重试节点「${node.name}」？该节点 attempt 将递增，下游被阻塞的节点会复位并重新派发。`,
    skip: `确认跳过节点「${node.name}」？该节点及其全部下游未完成节点将标记为已跳过，已入队/运行中的下游任务会被取消。`,
    cancel: `确认取消节点「${node.name}」？该节点标记为已取消，其下游未完成节点跳过，同级分支继续执行；若节点为运行中的写任务，写入可能不完整，请校验目标表。`,
  }
  try {
    await ElMessageBox.confirm(tips[action], `${labels[action]}节点`, {
      confirmButtonText: `确认${labels[action]}`,
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  nodeAction.value = action
  actionError.value = ''
  try {
    if (action === 'retry') await dagApi.retryDagNode(teamId.value, runId.value, node.nodeId)
    else if (action === 'skip') await dagApi.skipDagNode(teamId.value, runId.value, node.nodeId)
    else await dagApi.cancelDagNode(teamId.value, runId.value, node.nodeId)
    ElMessage.success(`已${labels[action]}节点「${node.name}」`)
    await loadDetail(true)
  } catch (error) {
    actionError.value = describeError(error)
    ElMessage.error(describeError(error))
    await loadDetail(true)
  } finally {
    nodeAction.value = null
  }
}

function openRerun(): void {
  rerunError.value = ''
  rerunNodeIds.value = []
  if (runSuccess.value) rerunMode.value = 'FULL'
  else rerunMode.value = 'FAILED_AND_DOWNSTREAM'
  rerunVisible.value = true
}

async function submitRerun(): Promise<void> {
  rerunError.value = ''
  if (runSuccess.value && rerunMode.value !== 'FULL') {
    rerunError.value = '对 SUCCESS 运行只允许选择 FULL 重跑'
    return
  }
  if (rerunMode.value === 'MANUAL' && rerunNodeIds.value.length === 0) {
    rerunError.value = 'MANUAL 重跑必须至少勾选一个节点'
    return
  }
  rerunSubmitting.value = true
  try {
    const payload = {
      mode: rerunMode.value,
      nodeIds: rerunMode.value === 'MANUAL' ? rerunNodeIds.value : undefined,
    }
    const created = await dagApi.rerunDag(teamId.value, runId.value, payload)
    rerunVisible.value = false
    ElMessage.success(`已创建重跑运行 #${created.id}`)
    await router.push(`/dag-runs/${created.id}`)
  } catch (error) {
    if (error instanceof ApiError) {
      if (error.code === 'DAG_RUN_ACTIVE') {
        const existing = (error.data as { existingRunId?: number } | null)?.existingRunId
        rerunError.value = existing
          ? `该 DAG 已有活跃运行 #${existing}，请先等待结束或取消后再重跑`
          : '该 DAG 已有活跃运行，请先等待结束或取消后再重跑'
      } else if (error.code === 'DAG_DISABLED') {
        rerunError.value = '作业 DAG 已停用，启用后才能重跑'
      } else {
        rerunError.value = describeError(error)
      }
    } else {
      rerunError.value = describeError(error)
    }
  } finally {
    rerunSubmitting.value = false
  }
}

function goExecution(taskId: number): void {
  void router.push(`/executions/${taskId}`)
}

function goDagDefinitions(): void {
  const repoId = run.value?.repositoryId
  void router.push({ path: '/dags', query: repoId ? { repositoryId: String(repoId) } : {} })
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="breadcrumb">
          <el-link :underline="false" @click="router.push('/dag-runs')">DAG 运行</el-link>
          <span>/</span>
          <span>运行 #{{ runId }}</span>
        </div>
        <div class="page-eyebrow" style="margin-top: 6px">04 / 作业 DAG · RUN DETAIL</div>
        <h1 class="page-title">
          DAG 运行 #{{ runId }}
          <StatusTag v-if="run" :status="run.status" kind="run" />
          <span v-if="run" class="title-extra">
            DAG #{{ run.dagId }} · 版本 v{{ run.dagVersion }} · {{ failurePolicyLabel(run.failurePolicy) }}
          </span>
        </h1>
      </div>
      <div class="page-actions">
        <el-button :loading="loading" @click="loadDetail(false)">刷新</el-button>
        <el-button
          v-if="run && canRun && !active"
          type="primary"
          @click="openRerun"
        >
          重跑
        </el-button>
        <el-button
          v-if="run && canRun && active"
          type="danger"
          :loading="cancellingRun"
          @click="cancelRun"
        >
          取消整图
        </el-button>
        <el-button @click="goDagDefinitions">DAG 定义</el-button>
        <el-button @click="router.push('/dag-runs')">返回列表</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="errorText" class="hint-box danger">
      {{ errorText }}
      <el-button link type="primary" @click="loadDetail(false)">重试</el-button>
    </div>

    <div v-if="actionError" class="hint-box danger">{{ actionError }}</div>

    <div v-if="isPartial" class="hint-box warn partial-callout">
      <strong>部分成功（PARTIAL_SUCCESS）：</strong>当前失败策略为 CONTINUE_ON_FAILURE，存在失败节点，但其余分支已完成。它不等同于全部成功，请检查失败节点原因及下游数据后再决定是否重跑。
    </div>
    <div v-else-if="runPaused" class="hint-box warn">
      <strong>已暂停（PAUSED）：</strong>失败策略为 PAUSE_ON_FAILURE，存在失败节点等待人工处理。可在节点详情或下方列表中对失败节点执行「重试」或「跳过」，也可以取消整图。
    </div>
    <div v-else-if="active && run" class="hint-box info">
      运行尚未结束（{{ dagRunStatusMeta(run.status).label }}），页面自动刷新中；可取消整图，或对排队/运行中的节点执行单节点取消。
      <template v-if="run && canRun">存在活跃运行时不能重跑，请等待其结束或先取消整图。</template>
    </div>

    <div v-if="run" class="stat-grid">
      <div class="stat-card">
        <div class="label">运行状态</div>
        <div class="value" style="font-size: 16px; padding-top: 4px">
          <StatusTag :status="run.status" kind="run" />
        </div>
        <div class="hint">{{ dagRunStatusMeta(run.status).hint || '—' }}</div>
      </div>
      <div class="stat-card">
        <div class="label">运行耗时</div>
        <div class="value">{{ runDuration }}</div>
        <div class="hint">开始 {{ formatTime(run.startedAt) }}</div>
      </div>
      <div class="stat-card">
        <div class="label">结束时间</div>
        <div class="value" style="font-size: 15px; padding-top: 5px">{{ formatTime(run.finishedAt) }}</div>
        <div class="hint">创建 {{ formatTime(run.createdAt) }}</div>
      </div>
      <div class="stat-card">
        <div class="label">触发人 ID</div>
        <div class="value">{{ run.triggeredBy ?? '—' }}</div>
        <div class="hint">DAG #{{ run.dagId }} · 定义版本 v{{ run.dagVersion }}</div>
      </div>
      <div class="stat-card">
        <div class="label">节点统计</div>
        <div class="node-stats">
          <span v-for="item in nodeStats" :key="item.key" class="node-stat">
            <StatusTag :status="item.key" kind="node" size="small" /> × {{ item.count }}
          </span>
          <span v-if="nodeStats.length === 0" class="muted">—</span>
        </div>
      </div>
      <div class="stat-card">
        <div class="label">重跑来源</div>
        <div class="value" style="font-size: 15px; padding-top: 5px">
          <template v-if="run.rerunOf">
            <el-link type="primary" :underline="false" @click="router.push(`/dag-runs/${run.rerunOf}`)">运行 #{{ run.rerunOf }}</el-link>
          </template>
          <template v-else>原始运行</template>
        </div>
        <div class="hint">{{ run.rerunOf ? rerunModeLabel(run.rerunMode) : '非重跑产生' }}</div>
      </div>
    </div>

    <div v-loading="loading" class="panel">
      <div class="panel-title">
        <span>拓扑图</span>
      </div>
      <DagGraph
        :nodes="graphNodes"
        :edges="graphEdges"
        :selected-node-id="selectedNodeId"
        @select="selectNode"
      />
    </div>

    <div v-if="selectedNode" class="panel node-detail">
      <div class="panel-title">
        <span>
          节点详情：{{ selectedNode.name }}
          <StatusTag :status="selectedNode.status" kind="node" style="margin-left: 8px" />
        </span>
        <div class="toolbar">
          <el-button
            v-if="canRun && canRetryNode(selectedNode)"
            size="small"
            type="primary"
            :loading="nodeAction === 'retry'"
            @click="handleNodeAction(selectedNode, 'retry')"
          >
            重试节点
          </el-button>
          <el-button
            v-if="canRun && canSkipNode(selectedNode)"
            size="small"
            type="warning"
            :loading="nodeAction === 'skip'"
            @click="handleNodeAction(selectedNode, 'skip')"
          >
            跳过节点
          </el-button>
          <el-button
            v-if="canRun && canCancelNode(selectedNode)"
            size="small"
            type="danger"
            plain
            :loading="nodeAction === 'cancel'"
            @click="handleNodeAction(selectedNode, 'cancel')"
          >
            取消节点
          </el-button>
        </div>
      </div>

      <div class="split-2">
        <el-descriptions :column="1" border size="small">
          <el-descriptions-item label="节点 ID / 名称">{{ selectedNode.nodeId }} / {{ selectedNode.name }}</el-descriptions-item>
          <el-descriptions-item label="状态">
            <StatusTag :status="selectedNode.status" kind="node" size="small" />
            <span v-if="selectedNode.skipReason" class="muted" style="margin-left: 8px">
              跳过原因：{{ skipReasonLabel(selectedNode.skipReason) }}
            </span>
          </el-descriptions-item>
          <el-descriptions-item label="尝试次数 attempt">{{ selectedNode.attempt }}</el-descriptions-item>
          <el-descriptions-item label="关联任务 taskId">
            <el-link v-if="selectedNode.taskId" type="primary" :underline="false" @click="goExecution(selectedNode.taskId)">
              执行任务 #{{ selectedNode.taskId }}（查看执行详情）
            </el-link>
            <span v-else class="muted">尚未创建任务</span>
          </el-descriptions-item>
          <el-descriptions-item label="优先级 priority">{{ selectedNode.priority }}</el-descriptions-item>
          <el-descriptions-item label="拓扑序号 topoSeq">{{ selectedNode.topoSeq }}</el-descriptions-item>
          <el-descriptions-item v-if="selectedGraphNode" label="节点类型 / 连接">
            {{ selectedGraphNode.nodeType }}
            · 连接 ID {{ selectedGraphNode.connectionId ?? '—' }}
          </el-descriptions-item>
        </el-descriptions>

        <div>
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="入队时间 queuedAt">{{ formatTime(selectedNode.queuedAt) }}</el-descriptions-item>
            <el-descriptions-item label="开始时间 startedAt">{{ formatTime(selectedNode.startedAt) }}</el-descriptions-item>
            <el-descriptions-item label="结束时间 finishedAt">{{ formatTime(selectedNode.finishedAt) }}</el-descriptions-item>
            <el-descriptions-item label="排队 / 执行耗时">
              <span v-if="selectedNode.queuedAt">
                排队 {{ selectedNode.startedAt || selectedNode.finishedAt ? formatDurationMs((durationBetween(selectedNode.queuedAt, selectedNode.startedAt ?? selectedNode.finishedAt, nowMs) ?? 0)) : '进行中' }}
              </span>
              <span v-if="selectedNode.startedAt">
                · 执行 {{ selectedNode.finishedAt || !['RUNNING'].includes(String(selectedNode.status).toUpperCase()) ? formatDurationMs(durationBetween(selectedNode.startedAt, selectedNode.finishedAt, nowMs) ?? 0) : '进行中' }}
              </span>
              <span v-if="!selectedNode.queuedAt && !selectedNode.startedAt" class="muted">尚未开始</span>
            </el-descriptions-item>
            <el-descriptions-item label="错误信息">
              <span v-if="selectedNode.error" class="error-text pre-wrap">{{ selectedNode.error }}</span>
              <span v-else class="muted">—</span>
            </el-descriptions-item>
            <el-descriptions-item label="跳过原因">
              <span v-if="selectedNode.skipReason">{{ skipReasonLabel(selectedNode.skipReason) }}（{{ selectedNode.skipReason }}）</span>
              <span v-else class="muted">—</span>
            </el-descriptions-item>
          </el-descriptions>

          <div v-if="selectedGraphNode?.sqlText" class="sql-preview">
            <div class="muted" style="font-size: 12px; margin-bottom: 4px">节点 SQL（来自运行快照）</div>
            <pre class="code-block">{{ selectedGraphNode.sqlText }}</pre>
          </div>
          <div v-else-if="selectedGraphNode?.scriptId" class="hint-box info" style="margin-top: 10px">
            该节点引用脚本 #{{ selectedGraphNode.scriptId }}（版本 {{ selectedGraphNode.scriptVersion ?? '当前版本' }}），SQL 内容在任务执行时按快照解析。
          </div>
        </div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-title">
        <span>节点时间线</span>
      </div>
      <DagTimeline :timeline="timeline" :now-ms="nowMs" />
    </div>

    <div class="panel">
      <div class="panel-title">
        <span>节点运行列表 <span class="sub">共 {{ nodes.length }} 个节点</span></span>
      </div>
      <el-table
        :data="nodes"
        border
        size="small"
        highlight-current-row
        :empty-text="'暂无节点运行数据'"
        @row-click="(row: RunNodeView) => selectNode(row.nodeId)"
      >
        <el-table-column label="节点" min-width="150">
          <template #default="scope">
            <span style="font-weight: 600">{{ scope.row.name }}</span>
            <span class="muted mono" style="margin-left: 6px; font-size: 11.5px">#{{ scope.row.nodeId }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="104">
          <template #default="scope">
            <StatusTag :status="scope.row.status" kind="node" size="small" />
          </template>
        </el-table-column>
        <el-table-column prop="attempt" label="attempt" width="84" align="center" />
        <el-table-column label="关联任务" width="110">
          <template #default="scope">
            <el-link v-if="scope.row.taskId" type="primary" :underline="false" @click.stop="goExecution(scope.row.taskId)">
              #{{ scope.row.taskId }}
            </el-link>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="入队 / 开始 / 结束" width="170">
          <template #default="scope">
            <div>{{ formatTime(scope.row.queuedAt) }}</div>
            <div class="muted">{{ formatTime(scope.row.startedAt) }}</div>
            <div class="muted">{{ formatTime(scope.row.finishedAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="错误 / 跳过原因" min-width="220">
          <template #default="scope">
            <div v-if="scope.row.error" class="error-text">{{ scope.row.error }}</div>
            <div v-if="scope.row.skipReason" class="muted">跳过：{{ skipReasonLabel(scope.row.skipReason) }}</div>
            <span v-if="!scope.row.error && !scope.row.skipReason" class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="scope">
            <div class="table-actions">
              <el-button size="small" @click.stop="selectNode(scope.row.nodeId)">查看</el-button>
              <template v-if="canRun">
                <el-button
                  v-if="canRetryNode(scope.row)"
                  size="small"
                  type="primary"
                  plain
                  :loading="nodeAction === 'retry'"
                  @click.stop="handleNodeAction(scope.row, 'retry')"
                >
                  重试
                </el-button>
                <el-button
                  v-if="canSkipNode(scope.row)"
                  size="small"
                  type="warning"
                  plain
                  :loading="nodeAction === 'skip'"
                  @click.stop="handleNodeAction(scope.row, 'skip')"
                >
                  跳过
                </el-button>
                <el-button
                  v-if="canCancelNode(scope.row)"
                  size="small"
                  type="danger"
                  plain
                  :loading="nodeAction === 'cancel'"
                  @click.stop="handleNodeAction(scope.row, 'cancel')"
                >
                  取消
                </el-button>
              </template>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="rerunVisible" title="重跑 DAG 运行" width="620px" :close-on-click-modal="false">
      <div class="dialog-guide">
        将基于运行 #{{ runId }} 的定义快照创建一次新的 DAG 运行（不改变原运行记录）；同一 DAG 同时只允许一个活跃运行。
        重跑不会修改原运行记录，新运行会出现在 DAG 运行列表中。
      </div>
      <div class="rerun-body">
        <div v-if="runSuccess" class="hint-box warn">
          原运行状态为 SUCCESS：后端只允许 FULL（全部节点）重跑，其他模式会返回 400 RERUN_MODE_NOT_ALLOWED。
        </div>
        <el-radio-group v-model="rerunMode" class="rerun-modes">
          <el-radio value="FAILED_AND_DOWNSTREAM" :disabled="runSuccess">失败节点及下游（FAILED_AND_DOWNSTREAM）</el-radio>
          <el-radio value="FULL">全部节点（FULL）</el-radio>
          <el-radio value="MANUAL" :disabled="runSuccess">手动选择节点（MANUAL）</el-radio>
        </el-radio-group>
        <div class="muted" style="font-size: 12.5px">{{ rerunModeHint }}</div>

        <div v-if="rerunMode === 'MANUAL'" class="manual-nodes">
          <div class="manual-title">选择需要重跑的节点（自动包含其全部下游）：</div>
          <el-checkbox-group v-model="rerunNodeIds">
            <div v-for="node in nodes" :key="node.nodeId" class="manual-item">
              <el-checkbox :value="node.nodeId">
                <span style="font-weight: 600">{{ node.name }}</span>
                <StatusTag :status="node.status" kind="node" size="small" style="margin-left: 6px" />
                <span class="muted mono" style="margin-left: 6px; font-size: 11.5px">#{{ node.nodeId }}</span>
              </el-checkbox>
            </div>
          </el-checkbox-group>
        </div>

        <div v-if="rerunError" class="hint-box danger">{{ rerunError }}</div>
      </div>
      <template #footer>
        <el-button @click="rerunVisible = false">取消</el-button>
        <el-button type="primary" :loading="rerunSubmitting" @click="submitRerun">确认重跑</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.title-extra {
  margin-left: 10px;
  font-size: 13px;
  font-weight: 500;
  color: var(--dwm-text-secondary);
  vertical-align: middle;
}

.partial-callout {
  border-width: 2px;
}

.node-stats {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 6px;
}

.node-stat {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 12px;
  color: var(--dwm-text-secondary);
}

.error-text {
  color: #a3221a;
  font-size: 12.5px;
  white-space: normal;
  word-break: break-word;
}

.sql-preview {
  margin-top: 10px;
}

.sql-preview .code-block {
  max-height: 220px;
}

.rerun-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.rerun-modes {
  display: flex;
  flex-direction: column;
  gap: 8px;
  align-items: flex-start;
}

.manual-nodes {
  border: 1px solid var(--dwm-border);
  border-radius: 5px;
  padding: 10px 12px;
  max-height: 240px;
  overflow: auto;
}

.manual-title {
  font-size: 12.5px;
  color: var(--dwm-text-secondary);
  margin-bottom: 6px;
}

.manual-item {
  padding: 2px 0;
}

:deep(.el-table__row) {
  cursor: pointer;
}
</style>
