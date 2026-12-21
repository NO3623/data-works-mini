<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { OpsActionType, OpsActionView, OverviewView, ProbeView, RunbookListView } from '@/types/api'
import * as monitorApi from '@/api/monitor'
import * as opsApi from '@/api/ops'
import QueueBoard from '@/components/QueueBoard.vue'
import StatusTag from '@/components/StatusTag.vue'
import PageGuide from '@/components/PageGuide.vue'
import { useTeamStore } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { describeError } from '@/utils/http'
import {
  OPS_ACTION_OPTIONS,
  OPS_ACTION_RISK,
  alertTypeLabel,
  heapLevelLabel,
  heapLevelTone,
  probeStatusLabel,
} from '@/utils/labels'
import { formatBytes, formatSeconds, formatTime, formatTimeShort } from '@/utils/format'

const router = useRouter()
const teamStore = useTeamStore()
const userStore = useUserStore()

const teamId = computed(() => teamStore.currentTeamId ?? 0)
const canRun = computed(() => teamStore.can('DEVELOPER'))
const isAdmin = computed(() => userStore.isAdmin)

const overview = ref<OverviewView | null>(null)
const overviewLoading = ref(false)
const overviewError = ref('')
const overviewLoadedAt = ref<number | null>(null)

const probes = ref<ProbeView[]>([])
const probesLoading = ref(false)
const probesError = ref('')

const runbooks = ref<RunbookListView | null>(null)
const runbooksLoading = ref(false)
const runbooksError = ref('')

const autoRefresh = ref(true)
const globalView = ref(false)
let timer: number | undefined

const opsForm = reactive({
  action: 'BACKUP_DATABASE' as OpsActionType,
  target: '',
  note: '',
  confirmed: false,
})
const opsSubmitting = ref(false)
const opsError = ref('')
const opsResult = ref<OpsActionView | null>(null)

const teamNames = computed<Record<string, string>>(() => {
  const map: Record<string, string> = {}
  for (const team of teamStore.teams) map[String(team.id)] = team.name
  return map
})

const heapList = computed(() => overview.value?.heapPressure ?? [])
const alerts = computed(() => overview.value?.alerts ?? [])
const stuckRuns = computed(() => overview.value?.dagStuckRuns ?? [])
const lastOverviewText = computed(() =>
  overviewLoadedAt.value ? formatTimeShort(new Date(overviewLoadedAt.value).toISOString()) : '—',
)
const opsRisk = computed(() => OPS_ACTION_RISK[opsForm.action] ?? '')

const guideLead = computed(
  () =>
    `${globalView.value ? '全局视角（平台 ADMIN）' : `当前团队：${teamStore.currentTeamName}`}。只读监控 + 运维指引 + 危险动作审计留痕；页面每 5 秒自动刷新（可关闭）。`,
)

const guidePoints = [
  {
    term: '队列与等待原因',
    desc: '等待原因：全局槽位（GLOBAL_SLOT）/ 团队配额（TEAM_QUOTA）/ 团队已暂停（TEAM_PAUSED）/ 代码库配额（REPOSITORY_QUOTA）/ DAG 并行配额（DAG_QUOTA）/ 等待锁（LOCK）/ 堆压力保护（HEAP_PRESSURE，仅拦截 READ 派发）。看板展示状态分布、等待原因分布与各团队排队/活跃。',
  },
  {
    term: 'HS2 堆压力',
    desc: '按 JMX 采集分为 NORMAL / WARN / CRITICAL / UNKNOWN；阈值：WARN ≥ 0.75 且持续 5 分钟，CRITICAL ≥ 0.90 时停止派发只读任务（READ），写任务不受该保护拦截。',
  },
  {
    term: '告警类型',
    desc: 'TEAM_ACTIVE_HIGH（团队活跃任务过高）/ DAG_STUCK（作业 DAG 运行卡住）/ HEAP_PRESSURE（堆压力告警）；卡住的 DAG 运行会单独列出未推进时长。',
  },
  {
    term: '连接探活',
    desc: '后台每 30 秒探活一次；平台 ADMIN 可切换全局视角查看全部团队连接，探活错误摘要已脱敏。',
  },
  {
    term: '运维动作留痕',
    desc: '危险动作仅记录审计留痕（executed=false），平台不执行任何清理、重启或备份命令；提交成功后右侧展示审计结果与人工执行指引，需由人工在维护窗口执行。',
  },
  {
    term: 'Runbook 指引',
    desc: '覆盖常见故障与危险动作说明；参考命令仅作展示（commandsDisplayOnly=true，autoExecuted=false），平台不会执行。',
  },
]

onMounted(async () => {
  await Promise.all([loadOverview(), loadProbes(), loadRunbooks()])
  timer = window.setInterval(() => {
    if (autoRefresh.value && document.visibilityState === 'visible') void silentRefresh()
  }, 5000)
})

onBeforeUnmount(() => {
  if (timer) window.clearInterval(timer)
})

watch(globalView, async () => {
  await Promise.all([loadOverview(), loadProbes()])
})

async function loadOverview(): Promise<void> {
  overviewLoading.value = true
  overviewError.value = ''
  try {
    overview.value = globalView.value ? await monitorApi.getGlobalOverview() : await monitorApi.getTeamOverview(teamId.value)
    overviewLoadedAt.value = Date.now()
  } catch (error) {
    overviewError.value = describeError(error)
  } finally {
    overviewLoading.value = false
  }
}

async function loadProbes(): Promise<void> {
  probesLoading.value = true
  probesError.value = ''
  try {
    probes.value = globalView.value ? await monitorApi.listAllProbes() : await monitorApi.listTeamProbes(teamId.value)
  } catch (error) {
    probesError.value = describeError(error)
  } finally {
    probesLoading.value = false
  }
}

async function loadRunbooks(): Promise<void> {
  runbooksLoading.value = true
  runbooksError.value = ''
  try {
    runbooks.value = await opsApi.listRunbooks(teamId.value)
  } catch (error) {
    runbooksError.value = describeError(error)
  } finally {
    runbooksLoading.value = false
  }
}

async function silentRefresh(): Promise<void> {
  try {
    overview.value = globalView.value ? await monitorApi.getGlobalOverview() : await monitorApi.getTeamOverview(teamId.value)
    overviewLoadedAt.value = Date.now()
    overviewError.value = ''
    probes.value = globalView.value ? await monitorApi.listAllProbes() : await monitorApi.listTeamProbes(teamId.value)
    probesError.value = ''
  } catch {
    // 轮询失败保留上次数据
  }
}

async function refreshAll(): Promise<void> {
  await Promise.all([loadOverview(), loadProbes(), loadRunbooks()])
}

function severityTagType(severity: string): 'danger' | 'warning' | 'info' | 'success' {
  const value = (severity || '').toUpperCase()
  if (value === 'CRITICAL' || value === 'DANGER') return 'danger'
  if (value === 'WARN' || value === 'WARNING') return 'warning'
  if (value === 'INFO') return 'success'
  return 'info'
}

function dangerLevelTagType(level: string): 'danger' | 'warning' | 'info' {
  const value = (level || '').toUpperCase()
  if (value === 'DANGER') return 'danger'
  if (value === 'WARN') return 'warning'
  return 'info'
}

function alertDetailText(detail: Record<string, unknown> | null): string {
  if (!detail) return ''
  const parts: string[] = []
  for (const [key, value] of Object.entries(detail)) {
    if (key === 'teamId' && teamNames.value[String(value)]) {
      parts.push(`teamId=${value}（${teamNames.value[String(value)]}）`)
    } else if (value !== null && typeof value === 'object') {
      parts.push(`${key}=${JSON.stringify(value)}`)
    } else {
      parts.push(`${key}=${String(value)}`)
    }
  }
  return parts.join('，')
}

function ratioText(ratio: number | null): string {
  if (ratio === null || ratio === undefined || Number.isNaN(ratio)) return '—'
  return `${(ratio * 100).toFixed(1)}%`
}

async function submitOpsAction(): Promise<void> {
  opsError.value = ''
  if (!canRun.value) {
    opsError.value = '提交运维动作申请需要 DEVELOPER 及以上角色'
    return
  }
  if (!opsForm.note.trim()) {
    opsError.value = '请填写操作说明 note（必填，最多 500 字符）'
    return
  }
  if (opsForm.note.trim().length > 500) {
    opsError.value = '操作说明过长（最多 500 字符）'
    return
  }
  if (opsForm.target.trim().length > 200) {
    opsError.value = 'target 过长（最多 200 字符）'
    return
  }
  if (!opsForm.confirmed) {
    opsError.value = '请先勾选确认：我已知悉该动作由人工执行且平台仅记录审计'
    return
  }
  const actionLabel = OPS_ACTION_OPTIONS.find((item) => item.value === opsForm.action)?.label ?? opsForm.action
  try {
    await ElMessageBox.confirm(
      `危险运维动作二次确认：${actionLabel}\n${opsRisk.value}\n\n平台不会自动执行任何命令，仅记录 WARN 审计（executed=false），需由人工在维护窗口执行。确认提交？`,
      '确认提交运维动作申请',
      {
        confirmButtonText: '确认提交（仅记录审计）',
        cancelButtonText: '取消',
        type: 'error',
        confirmButtonClass: 'el-button--danger',
      },
    )
  } catch {
    return
  }
  opsSubmitting.value = true
  try {
    opsResult.value = await opsApi.requestOpsAction(teamId.value, {
      action: opsForm.action,
      confirm: true,
      note: opsForm.note.trim(),
      target: opsForm.target.trim() || undefined,
    })
    ElMessage.success('已记录审计，需人工执行（executed=false）')
    opsForm.note = ''
    opsForm.target = ''
    opsForm.confirmed = false
    await loadOverview()
  } catch (error) {
    opsError.value = describeError(error)
  } finally {
    opsSubmitting.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="page-eyebrow">05 / 观测 · MONITOR &amp; OPS</div>
        <h1 class="page-title">监控与运维</h1>
      </div>
      <div class="page-actions">
        <el-switch v-if="isAdmin" v-model="globalView" active-text="全局视角" inactive-text="团队视角" />
        <el-switch v-model="autoRefresh" active-text="自动刷新（5 秒）" />
        <el-button :loading="overviewLoading || probesLoading" @click="refreshAll">立即刷新</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="overviewError" class="hint-box danger">
      {{ overviewError }}
      <el-button link type="primary" @click="loadOverview">重试</el-button>
    </div>

    <!-- ============================== 概览指标 ============================== -->
    <div class="panel">
      <div class="panel-title">
        <span>
          {{ globalView ? '全局概览' : '团队概览' }}
          <span class="sub">最近刷新：{{ lastOverviewText }} · 生成时间 {{ formatTime(overview?.generatedAt) }}</span>
        </span>
      </div>

      <div v-if="overview" class="stat-grid">
        <div class="stat-card">
          <div class="label">活跃任务总数</div>
          <div class="value">{{ overview.activeTotal }}</div>
          <div class="hint">当前 RUNNING 任务</div>
        </div>
        <div class="stat-card">
          <div class="label">READ 活跃</div>
          <div class="value" style="color: #2c4a7a">{{ overview.activeByType.READ ?? 0 }}</div>
          <div class="hint">只读查询</div>
        </div>
        <div class="stat-card">
          <div class="label">WRITE 活跃</div>
          <div class="value" style="color: #8a5600">{{ overview.activeByType.WRITE ?? 0 }}</div>
          <div class="hint">写入任务（全局写并发受控）</div>
        </div>
        <div class="stat-card">
          <div class="label">队列深度</div>
          <div class="value">{{ overview.queueDepth }}</div>
          <div class="hint">QUEUED + WAITING</div>
        </div>
        <div class="stat-card">
          <div class="label">重试次数（累计）</div>
          <div class="value">{{ overview.retryTotal }}</div>
          <div class="hint">自动重试累计</div>
        </div>
        <div class="stat-card">
          <div class="label">锁过期回收（累计）</div>
          <div class="value">{{ overview.lockExpiredTotal }}</div>
          <div class="hint">心跳过期被回收的锁</div>
        </div>
        <div class="stat-card" :class="overview.dagStuckSeconds > 0 ? 'warn' : ''">
          <div class="label">DAG 卡住时长</div>
          <div class="value" style="font-size: 18px">{{ formatSeconds(overview.dagStuckSeconds) }}</div>
          <div class="hint">活跃运行最长未推进时长</div>
        </div>
        <div class="stat-card" :class="overview.crossTeamAccessDenied > 0 ? 'danger' : ''">
          <div class="label">跨团队拒绝计数</div>
          <div class="value">{{ overview.crossTeamAccessDenied }}</div>
          <div class="hint">跨团队库引用被拦截（已记审计）</div>
        </div>
      </div>
      <div v-else-if="overviewLoading" class="muted" style="padding: 16px">加载中…</div>
    </div>

    <!-- ============================== 队列看板 ============================== -->
    <div v-if="overview" class="panel">
      <div class="panel-title">
        <span>队列与并发看板</span>
      </div>
      <QueueBoard
        :by-status="overview.tasksByStatus"
        :wait-reasons="overview.waitReasons"
        :active-by-type="overview.activeByType"
        :active-total="overview.activeTotal"
        :queue-depth="overview.queueDepth"
        :queued-by-team="overview.queuedByTeam"
        :active-by-team="overview.activeByTeam"
        :team-names="teamNames"
      />
    </div>

    <!-- ============================== 堆压力与告警 ============================== -->
    <div class="split-2">
      <div v-if="overview" class="panel">
        <div class="panel-title">
          <span>HS2 堆压力</span>
        </div>
        <div v-if="heapList.length === 0" class="muted empty-block">暂无堆压力数据（可能未启用 JMX 探测或尚未完成首次采集）。</div>
        <div v-for="heap in heapList" :key="heap.host" class="heap-card">
          <div class="heap-head">
            <div>
              <span class="mono heap-host">{{ heap.host }}</span>
              <span class="status-tag" :class="`tone-${heapLevelTone(heap.level)}`" style="margin-left: 8px">
                {{ heapLevelLabel(heap.level) }}
              </span>
            </div>
            <div class="heap-ratio">{{ ratioText(heap.ratio) }}</div>
          </div>
          <div class="heap-bar">
            <div
              class="heap-bar-fill"
              :class="`level-${(heap.level || 'UNKNOWN').toLowerCase()}`"
              :style="{ width: `${Math.min(100, Math.max(0, (heap.ratio ?? 0) * 100))}%` }"
            />
          </div>
          <div class="heap-meta">
            <span>已用 {{ formatBytes(heap.heapUsed) }} / 上限 {{ formatBytes(heap.heapMax) }}</span>
            <span>只读派发：{{ heap.blocksReadDispatch ? '已阻断（CRITICAL）' : '正常' }}</span>
            <span>更新于 {{ formatTime(heap.updatedAt) }}</span>
          </div>
          <div v-if="heap.reason" class="muted" style="font-size: 12px; margin-top: 4px">说明：{{ heap.reason }}</div>
        </div>
      </div>

      <div v-if="overview" class="panel">
        <div class="panel-title">
          <span>告警列表</span>
          <el-tag :type="alerts.length > 0 ? 'danger' : 'success'" size="small" effect="plain">
            {{ alerts.length > 0 ? `${alerts.length} 条告警` : '无告警' }}
          </el-tag>
        </div>
        <div v-if="alerts.length === 0" class="hint-box success">当前没有触发的告警。</div>
        <div v-for="(alert, index) in alerts" :key="`${alert.type}-${index}`" class="alert-card">
          <div class="alert-head">
            <el-tag :type="severityTagType(alert.severity)" size="small" effect="dark">{{ alert.severity }}</el-tag>
            <span class="alert-type">{{ alertTypeLabel(alert.type) }}</span>
            <span class="muted mono" style="font-size: 11.5px">{{ alert.type }}</span>
          </div>
          <div class="alert-msg">{{ alert.message }}</div>
          <div v-if="alertDetailText(alert.detail)" class="muted alert-detail">{{ alertDetailText(alert.detail) }}</div>
        </div>

        <template v-if="stuckRuns.length > 0">
          <div class="sub-title" style="margin-top: 12px">卡住的 DAG 运行（{{ stuckRuns.length }}）</div>
          <el-table :data="stuckRuns" border size="small">
            <el-table-column label="运行" width="90">
              <template #default="scope">
                <el-link type="primary" :underline="false" @click="router.push(`/dag-runs/${scope.row.runId}`)">
                  #{{ scope.row.runId }}
                </el-link>
              </template>
            </el-table-column>
            <el-table-column label="DAG" width="90">
              <template #default="scope">#{{ scope.row.dagId }}</template>
            </el-table-column>
            <el-table-column label="状态" width="110">
              <template #default="scope">
                <StatusTag :status="scope.row.status" kind="run" size="small" />
              </template>
            </el-table-column>
            <el-table-column label="未推进时长">
              <template #default="scope">{{ formatSeconds(scope.row.ageSeconds) }}</template>
            </el-table-column>
          </el-table>
        </template>
      </div>
    </div>

    <!-- ============================== 连接探活 ============================== -->
    <div class="panel">
      <div class="panel-title">
        <span>连接探活 <span class="sub">{{ globalView ? '全部团队连接（平台 ADMIN）' : '当前团队连接' }}</span></span>
        <el-button size="small" :loading="probesLoading" @click="loadProbes">刷新探活</el-button>
      </div>
      <div v-if="probesError" class="hint-box danger">
        {{ probesError }}
        <el-button link type="primary" @click="loadProbes">重试</el-button>
      </div>
      <el-table v-loading="probesLoading" :data="probes" border size="small" :empty-text="'暂无探活记录（连接创建后由后台探活任务定期检测）'">
        <el-table-column label="连接" min-width="180">
          <template #default="scope">
            <span style="font-weight: 600">{{ scope.row.connectionName }}</span>
            <span class="muted mono" style="margin-left: 6px; font-size: 11.5px">#{{ scope.row.connectionId }}</span>
          </template>
        </el-table-column>
        <el-table-column v-if="globalView" label="团队" min-width="140">
          <template #default="scope">
            {{ scope.row.teamId ? teamNames[String(scope.row.teamId)] ?? `#${scope.row.teamId}` : '—' }}
          </template>
        </el-table-column>
        <el-table-column label="状态" width="130">
          <template #default="scope">
            <el-tag
              :type="String(scope.row.status).toUpperCase() === 'UP' ? 'success' : String(scope.row.status).toUpperCase() === 'DOWN' ? 'danger' : 'info'"
              size="small"
              effect="plain"
            >
              {{ probeStatusLabel(scope.row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="延迟" width="100">
          <template #default="scope">{{ scope.row.latencyMs }} ms</template>
        </el-table-column>
        <el-table-column label="最近检查时间" width="160">
          <template #default="scope">{{ formatTime(scope.row.checkedAt) }}</template>
        </el-table-column>
        <el-table-column label="错误摘要（已脱敏）" min-width="260">
          <template #default="scope">
            <span v-if="scope.row.errorSummary" class="error-summary">{{ scope.row.errorSummary }}</span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- ============================== 运维动作 ============================== -->
    <div class="panel">
      <div class="panel-title">
        <span>运维动作申请</span>
      </div>
      <div class="ops-grid">
        <div>
          <div class="form">
            <label class="field">
              <span>动作类型 <em>*</em></span>
              <el-select v-model="opsForm.action" style="width: 100%">
                <el-option v-for="opt in OPS_ACTION_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
              </el-select>
            </label>
            <div class="hint-box danger">{{ opsRisk }}</div>
            <label class="field">
              <span>目标对象 target（可选，最多 200 字符）</span>
              <el-input v-model="opsForm.target" placeholder="例如：hive-minicluster / /opt/hive/data/warehouse/teamcode_db" maxlength="200" />
            </label>
            <label class="field">
              <span>操作说明 note <em>*</em>（最多 500 字符）</span>
              <el-input v-model="opsForm.note" type="textarea" :rows="3" maxlength="500" show-word-limit placeholder="必填：说明原因、范围、已完成的备份与审批信息" />
            </label>
            <el-checkbox v-model="opsForm.confirmed">
              我已知悉：该动作不会被平台自动执行，仅记录 WARN 审计（executed=false），需由人工在维护窗口执行
            </el-checkbox>
            <div v-if="!canRun" class="hint-box info">提交运维动作申请需要 DEVELOPER 及以上角色；当前角色仅可查看。</div>
            <div v-if="opsError" class="hint-box danger">{{ opsError }}</div>
            <div class="toolbar">
              <el-button type="danger" :loading="opsSubmitting" :disabled="!canRun" @click="submitOpsAction">
                提交运维动作申请（需二次确认）
              </el-button>
            </div>
          </div>
        </div>

        <div>
          <div v-if="opsResult" class="ops-result">
            <div class="ops-result-head">
              <el-tag type="danger" effect="dark" size="small">{{ opsResult.severity }}</el-tag>
              <span class="ops-result-title">{{ opsResult.actionLabel }}</span>
              <span class="muted mono" style="font-size: 11.5px">{{ opsResult.action }}</span>
            </div>
            <div class="hint-box success" style="margin-top: 8px">
              <strong>{{ opsResult.message }}</strong>（已记录审计，需人工执行）
            </div>
            <el-descriptions :column="1" border size="small" style="margin-top: 8px">
              <el-descriptions-item label="审计动作">{{ opsResult.auditAction }}</el-descriptions-item>
              <el-descriptions-item label="审计是否已记录">{{ opsResult.auditRecorded ? '是' : '否' }}</el-descriptions-item>
              <el-descriptions-item label="是否已执行 executed">
                <el-tag :type="opsResult.executed ? 'danger' : 'info'" size="small" effect="plain">
                  {{ opsResult.executed ? 'true（已执行）' : 'false（未执行，需人工执行）' }}
                </el-tag>
              </el-descriptions-item>
              <el-descriptions-item label="请求时间">{{ formatTime(opsResult.requestedAt) }}</el-descriptions-item>
              <el-descriptions-item label="人工执行指引">
                <span class="pre-wrap">{{ opsResult.guidance }}</span>
              </el-descriptions-item>
            </el-descriptions>
          </div>
          <div v-else class="hint-box info ops-empty">
            提交成功后，这里会展示审计留痕结果（auditRecorded / executed=false）以及人工执行指引。
          </div>
        </div>
      </div>
    </div>

    <!-- ============================== Runbook 指引 ============================== -->
    <div class="panel">
      <div class="panel-title">
        <span>Runbook 运维指引</span>
        <el-tag v-if="runbooks" size="small" :type="runbooks.commandsDisplayOnly ? 'info' : 'warning'" effect="plain">
          {{ runbooks.commandsDisplayOnly ? '命令仅展示（commandsDisplayOnly=true）' : '请确认命令展示策略' }}
        </el-tag>
      </div>
      <div v-if="runbooksError" class="hint-box danger">
        {{ runbooksError }}
        <el-button link type="primary" @click="loadRunbooks">重试</el-button>
      </div>
      <div v-else v-loading="runbooksLoading">
        <el-collapse v-if="runbooks && runbooks.runbooks.length > 0" accordion>
          <el-collapse-item v-for="book in runbooks.runbooks" :key="book.id" :name="book.id">
            <template #title>
              <span class="rb-title">{{ book.title }}</span>
              <el-tag size="small" type="info" effect="plain" style="margin-left: 8px">{{ book.category }}</el-tag>
              <el-tag size="small" :type="dangerLevelTagType(book.dangerLevel)" effect="plain" style="margin-left: 6px">
                {{ book.dangerLevel }}
              </el-tag>
              <span class="muted mono" style="margin-left: 8px; font-size: 11.5px">{{ book.id }}</span>
            </template>
            <div class="rb-body">
              <div class="rb-row">
                <div class="rb-label">症状 / 触发场景</div>
                <div>{{ book.symptom }}</div>
              </div>
              <div class="rb-row">
                <div class="rb-label">处置步骤</div>
                <ol class="rb-steps">
                  <li v-for="(step, index) in book.steps" :key="index">{{ step }}</li>
                </ol>
              </div>
              <div class="rb-row">
                <div class="rb-label">参考命令（仅展示，平台不会执行）</div>
                <pre class="code-block rb-commands">{{ book.commands.join('\n') }}</pre>
              </div>
              <div class="rb-row">
                <div class="rb-label">注意事项</div>
                <ul class="rb-warnings">
                  <li v-for="(warning, index) in book.warnings" :key="index">{{ warning }}</li>
                </ul>
              </div>
              <div class="muted" style="font-size: 12px">autoExecuted：{{ book.autoExecuted ? 'true' : 'false（平台不自动执行）' }}</div>
            </div>
          </el-collapse-item>
        </el-collapse>
        <div v-else-if="!runbooksLoading" class="muted empty-block">暂无 Runbook 指引</div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.empty-block {
  padding: 18px 4px;
  font-size: 13px;
}

.heap-card {
  border: 1px solid var(--dwm-border);
  border-radius: 5px;
  padding: 10px 12px;
  background: var(--dwm-panel-alt);
  margin-bottom: 8px;
}

.heap-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
}

.heap-host {
  font-weight: 700;
  font-size: 12.5px;
}

.heap-ratio {
  font-family: var(--dwm-font-display);
  font-size: 22px;
  font-weight: 700;
}

.heap-bar {
  height: 10px;
  border-radius: 2px;
  background: #e9e1d0;
  overflow: hidden;
  margin: 8px 0 6px;
}

.heap-bar-fill {
  height: 100%;
  border-radius: 2px;
  background: #8a8578;
  transition: width 0.3s ease;
}

.heap-bar-fill.level-normal {
  background: #2f7d4f;
}

.heap-bar-fill.level-warn {
  background: #b7791f;
}

.heap-bar-fill.level-critical {
  background: #b42318;
}

.heap-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  font-family: var(--dwm-font-mono);
  font-size: 11.5px;
  color: var(--dwm-text-secondary);
}

.alert-card {
  border: 1px solid var(--dwm-border);
  border-left: 4px solid #b7791f;
  border-radius: 5px;
  padding: 8px 12px;
  margin-bottom: 8px;
  background: #fbf6ea;
}

.alert-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.alert-type {
  font-weight: 700;
  font-size: 13px;
}

.alert-msg {
  margin-top: 4px;
  font-size: 13px;
}

.alert-detail {
  margin-top: 2px;
  font-size: 12px;
  font-family: var(--dwm-font-mono);
  word-break: break-all;
}

.sub-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--dwm-text-secondary);
  margin-bottom: 6px;
}

.error-summary {
  color: #a3221a;
  font-size: 12.5px;
  white-space: normal;
  word-break: break-word;
}

.ops-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 16px;
  align-items: start;
}

.form {
  display: flex;
  flex-direction: column;
  gap: 11px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 13px;
  color: var(--dwm-text-secondary);
}

.field em {
  color: #b42318;
  font-style: normal;
}

.ops-result {
  border: 1px solid #ecc4ba;
  border-radius: 5px;
  padding: 12px 14px;
  background: #fbf3ef;
}

.ops-result-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.ops-result-title {
  font-weight: 700;
  font-size: 14.5px;
}

.ops-empty {
  line-height: 1.8;
}

.rb-title {
  font-weight: 700;
  font-size: 13.5px;
}

.rb-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 4px 4px 6px;
}

.rb-row {
  font-size: 13px;
}

.rb-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--dwm-text-secondary);
  margin-bottom: 4px;
}

.rb-steps,
.rb-warnings {
  margin: 0;
  padding-left: 20px;
  line-height: 1.8;
}

.rb-commands {
  max-height: 200px;
  white-space: pre-wrap;
}
</style>
