<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { ColumnInfo, ConnectionView, DdlView, ResultView, SampleView, TaskView } from '@/types/api'
import * as connectionApi from '@/api/connections'
import * as catalogApi from '@/api/catalog'
import * as executionApi from '@/api/execution'
import StatusTag from '@/components/StatusTag.vue'
import ResultTable from '@/components/ResultTable.vue'
import PageGuide from '@/components/PageGuide.vue'
import { useTeamStore } from '@/stores/team'
import { ApiError, describeError } from '@/utils/http'
import { errorCodeLabel, waitReasonLabel } from '@/utils/labels'
import { isActiveTaskStatus, isTerminalTaskStatus } from '@/utils/format'

const router = useRouter()
const teamStore = useTeamStore()

const teamId = computed(() => teamStore.currentTeamId ?? 0)
const canSample = computed(() => teamStore.can('DEVELOPER'))

const connections = ref<ConnectionView[]>([])
const connectionsLoading = ref(false)
const connectionsError = ref('')
const selectedConnectionId = ref<number | null>(null)

const databases = ref<string[]>([])
const databasesLoading = ref(false)
const databasesError = ref('')
const selectedDatabase = ref<string>('')

const tables = ref<string[]>([])
const tablesLoading = ref(false)
const tablesError = ref('')
const selectedTable = ref<string>('')

const detailTab = ref<'columns' | 'partitions' | 'ddl'>('columns')
const columns = ref<ColumnInfo[]>([])
const partitions = ref<string[]>([])
const ddl = ref<DdlView | null>(null)
const columnsLoading = ref(false)
const partitionsLoading = ref(false)
const ddlLoading = ref(false)
const columnsError = ref('')
const partitionsError = ref('')
const ddlError = ref('')

/* --------------------------------- 采样 --------------------------------- */
const sampleLimit = ref(100)
const sampleSubmitting = ref(false)
const sampleError = ref('')
const sampleInfo = ref<SampleView | null>(null)
const sampleTask = ref<TaskView | null>(null)
const sampleResult = ref<ResultView | null>(null)
const sampleResultError = ref('')
const sampleResultLoading = ref(false)
const sampleFinishedAt = ref<number | null>(null)
let sampleTimer: number | undefined

const selectedConnection = computed(
  () => connections.value.find((conn) => conn.id === selectedConnectionId.value) ?? null,
)
const sampleActive = computed(() => {
  if (!sampleTask.value) return false
  return isActiveTaskStatus(sampleTask.value.status)
})
const sampleStatusText = computed(() => (sampleTask.value?.status ?? '').toUpperCase())

const guideLead = computed(
  () =>
    `选择当前团队 ${teamStore.currentTeamName} 的连接，浏览有团队库前缀的数据库与表，查看列 / 分区 / DDL，并可提交采样查询。元数据带 60 秒缓存；采样以 READ 任务进入共享执行队列。`,
)

const guidePoints = [
  {
    term: '浏览范围',
    desc: '仅展示带当前团队前缀（teamcode_）的数据库；未发现时请确认所选连接可用且团队 code 正确。',
  },
  {
    term: '元数据缓存',
    desc: '数据库 / 表 / 列 / 分区 / DDL 元数据带 60 秒缓存；点击「重新加载元数据」可刷新当前表，Hive 不可用时返回 503 HIVE_UNAVAILABLE。',
  },
  {
    term: '采样规则',
    desc: '采样以 SELECT * ... LIMIT N 提交为 READ 任务，走共享执行队列；排队受全局槽位、团队配额、代码库配额、堆压力保护等约束，等待原因实时显示；默认 100 行，最大 500 行。',
  },
  {
    term: '权限与刷新',
    desc: '采样提交需要 DEVELOPER 及以上角色，其他角色仅可浏览元数据；采样任务进行中每 1.5 秒自动刷新状态，成功后展示结果表格预览。',
  },
]

onMounted(async () => {
  await loadConnections()
})

onBeforeUnmount(() => {
  stopSamplePolling()
})

async function loadConnections(): Promise<void> {
  if (!teamId.value) return
  connectionsLoading.value = true
  connectionsError.value = ''
  try {
    connections.value = await connectionApi.listConnections(teamId.value)
    const enabled = connections.value.filter((conn) => conn.enabled)
    if (selectedConnectionId.value === null && enabled.length > 0) {
      selectedConnectionId.value = enabled[0].id
      await loadDatabases()
    }
  } catch (error) {
    connectionsError.value = describeError(error)
  } finally {
    connectionsLoading.value = false
  }
}

function hiveErrorText(error: unknown): string {
  if (error instanceof ApiError && (error.status === 503 || error.code === 'HIVE_UNAVAILABLE')) {
    return `Hive 暂不可用（503 HIVE_UNAVAILABLE）：${error.message}。请确认 Hive 容器 / HS2 已启动，或查看「监控与运维」中的探活与 Runbook 指引。`
  }
  return describeError(error)
}

async function handleConnectionChange(): Promise<void> {
  selectedDatabase.value = ''
  selectedTable.value = ''
  databases.value = []
  tables.value = []
  resetTableDetail()
  resetSample()
  await loadDatabases()
}

async function loadDatabases(): Promise<void> {
  if (!teamId.value || selectedConnectionId.value === null) return
  databasesLoading.value = true
  databasesError.value = ''
  try {
    databases.value = await catalogApi.listDatabases(teamId.value, selectedConnectionId.value)
  } catch (error) {
    databases.value = []
    databasesError.value = hiveErrorText(error)
  } finally {
    databasesLoading.value = false
  }
}

async function selectDatabase(database: string): Promise<void> {
  if (selectedDatabase.value === database) return
  selectedDatabase.value = database
  selectedTable.value = ''
  tables.value = []
  resetTableDetail()
  resetSample()
  await loadTables()
}

async function loadTables(): Promise<void> {
  if (!teamId.value || selectedConnectionId.value === null || !selectedDatabase.value) return
  tablesLoading.value = true
  tablesError.value = ''
  try {
    tables.value = await catalogApi.listTables(teamId.value, selectedConnectionId.value, selectedDatabase.value)
  } catch (error) {
    tables.value = []
    tablesError.value = hiveErrorText(error)
  } finally {
    tablesLoading.value = false
  }
}

function resetTableDetail(): void {
  columns.value = []
  partitions.value = []
  ddl.value = null
  columnsError.value = ''
  partitionsError.value = ''
  ddlError.value = ''
}

async function selectTable(table: string): Promise<void> {
  if (selectedTable.value === table && ddl.value) return
  selectedTable.value = table
  resetTableDetail()
  resetSample()
  await Promise.all([loadColumns(), loadPartitions(), loadDdl()])
}

async function loadColumns(): Promise<void> {
  if (!teamId.value || selectedConnectionId.value === null || !selectedDatabase.value || !selectedTable.value) return
  columnsLoading.value = true
  columnsError.value = ''
  try {
    columns.value = await catalogApi.listColumns(
      teamId.value,
      selectedConnectionId.value,
      selectedDatabase.value,
      selectedTable.value,
    )
  } catch (error) {
    columnsError.value = hiveErrorText(error)
  } finally {
    columnsLoading.value = false
  }
}

async function loadPartitions(): Promise<void> {
  if (!teamId.value || selectedConnectionId.value === null || !selectedDatabase.value || !selectedTable.value) return
  partitionsLoading.value = true
  partitionsError.value = ''
  try {
    partitions.value = await catalogApi.listPartitions(
      teamId.value,
      selectedConnectionId.value,
      selectedDatabase.value,
      selectedTable.value,
    )
  } catch (error) {
    partitionsError.value = hiveErrorText(error)
  } finally {
    partitionsLoading.value = false
  }
}

async function loadDdl(): Promise<void> {
  if (!teamId.value || selectedConnectionId.value === null || !selectedDatabase.value || !selectedTable.value) return
  ddlLoading.value = true
  ddlError.value = ''
  try {
    ddl.value = await catalogApi.getTableDdl(
      teamId.value,
      selectedConnectionId.value,
      selectedDatabase.value,
      selectedTable.value,
    )
  } catch (error) {
    ddlError.value = hiveErrorText(error)
  } finally {
    ddlLoading.value = false
  }
}

function resetSample(): void {
  stopSamplePolling()
  sampleError.value = ''
  sampleInfo.value = null
  sampleTask.value = null
  sampleResult.value = null
  sampleResultError.value = ''
  sampleResultLoading.value = false
  sampleFinishedAt.value = null
}

function stopSamplePolling(): void {
  if (sampleTimer) {
    window.clearInterval(sampleTimer)
    sampleTimer = undefined
  }
}

async function submitSample(): Promise<void> {
  if (!teamId.value || selectedConnectionId.value === null || !selectedDatabase.value || !selectedTable.value) return
  resetSample()
  if (sampleLimit.value < 1 || sampleLimit.value > 500) {
    sampleError.value = '采样行数需为 1–500 之间的整数'
    return
  }
  sampleSubmitting.value = true
  try {
    const info = await catalogApi.submitSample(
      teamId.value,
      selectedConnectionId.value,
      selectedDatabase.value,
      selectedTable.value,
      sampleLimit.value,
    )
    sampleInfo.value = info
    ElMessage.success(`采样已提交为只读任务 #${info.taskId}，走共享执行队列`)
    await refreshSampleTask()
    stopSamplePolling()
    sampleTimer = window.setInterval(() => {
      if (document.visibilityState !== 'visible') return
      if (sampleTask.value && isActiveTaskStatus(sampleTask.value.status)) void refreshSampleTask()
    }, 1500)
  } catch (error) {
    sampleError.value = hiveErrorText(error)
  } finally {
    sampleSubmitting.value = false
  }
}

async function refreshSampleTask(): Promise<void> {
  if (!teamId.value || !sampleInfo.value) return
  try {
    const task = await executionApi.getExecution(teamId.value, sampleInfo.value.taskId)
    sampleTask.value = task
    const status = (task.status || '').toUpperCase()
    if (isTerminalTaskStatus(status)) {
      stopSamplePolling()
      sampleFinishedAt.value = Date.now()
      if (status === 'SUCCESS') await loadSampleResult(task.id)
    }
  } catch (error) {
    sampleError.value = describeError(error)
    stopSamplePolling()
  }
}

async function loadSampleResult(taskId: number): Promise<void> {
  if (!teamId.value) return
  sampleResultLoading.value = true
  sampleResultError.value = ''
  try {
    sampleResult.value = await executionApi.getExecutionResult(teamId.value, taskId)
  } catch (error) {
    sampleResultError.value = describeError(error)
  } finally {
    sampleResultLoading.value = false
  }
}

function openSampleTask(): void {
  if (!sampleInfo.value) return
  void router.push(`/executions/${sampleInfo.value.taskId}`)
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="page-eyebrow">02 / 数据接入 · CATALOG</div>
        <h1 class="page-title">集群数据查询</h1>
      </div>
      <div class="page-actions">
        <el-button :loading="databasesLoading" @click="loadDatabases">刷新数据库</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="connectionsError" class="hint-box danger">
      {{ connectionsError }}
      <el-button link type="primary" @click="loadConnections">重试</el-button>
    </div>
    <div v-if="!connectionsLoading && connections.length === 0 && !connectionsError" class="hint-box info">
      当前团队还没有连接。请先到「连接管理」创建并启用 Hive 连接。
      <el-button link type="primary" @click="router.push('/connections')">前往连接管理</el-button>
    </div>

    <div class="panel">
      <div class="toolbar">
        <span class="secondary" style="font-weight: 600">连接</span>
        <el-select
          v-model="selectedConnectionId"
          :loading="connectionsLoading"
          placeholder="选择连接"
          style="width: 320px"
          @change="handleConnectionChange"
        >
          <el-option
            v-for="conn in connections"
            :key="conn.id"
            :label="`${conn.name}（${conn.clusterRef}）${conn.enabled ? '' : ' · 已停用'}`"
            :value="conn.id"
            :disabled="!conn.enabled"
          />
        </el-select>
        <span v-if="selectedConnection" class="muted" style="font-size: 12px">
          集群：{{ selectedConnection.clusterRef }} · JDBC：{{ selectedConnection.jdbcUrl }}
        </span>
      </div>
    </div>

    <div class="catalog-grid">
      <div class="panel list-panel">
        <div class="panel-title">
          <span>数据库 <span class="sub">仅团队前缀</span></span>
        </div>
        <div v-if="databasesError" class="hint-box danger error-box">
          {{ databasesError }}
          <div><el-button size="small" @click="loadDatabases">重试</el-button></div>
        </div>
        <div v-else-if="!selectedConnectionId" class="muted empty-box">请先选择连接</div>
        <div v-else v-loading="databasesLoading" class="list-box">
          <div v-if="!databasesLoading && databases.length === 0" class="muted empty-box">
            未发现带团队前缀的数据库（前缀 {{ teamStore.currentTeam?.code ?? 'teamcode' }}_）
          </div>
          <div
            v-for="db in databases"
            :key="db"
            class="list-item mono"
            :class="{ active: db === selectedDatabase }"
            @click="selectDatabase(db)"
          >
            {{ db }}
          </div>
        </div>
      </div>

      <div class="panel list-panel">
        <div class="panel-title">
          <span>表 <span class="sub">{{ selectedDatabase || '未选库' }}</span></span>
        </div>
        <div v-if="tablesError" class="hint-box danger error-box">
          {{ tablesError }}
          <div><el-button size="small" @click="loadTables">重试</el-button></div>
        </div>
        <div v-else-if="!selectedDatabase" class="muted empty-box">请先在左侧选择数据库</div>
        <div v-else v-loading="tablesLoading" class="list-box">
          <div v-if="!tablesLoading && tables.length === 0" class="muted empty-box">该库下暂无表</div>
          <div
            v-for="tbl in tables"
            :key="tbl"
            class="list-item mono"
            :class="{ active: tbl === selectedTable }"
            @click="selectTable(tbl)"
          >
            {{ tbl }}
          </div>
        </div>
      </div>

      <div class="panel detail-panel">
        <template v-if="selectedTable">
          <div class="detail-head">
            <div>
              <div class="detail-title mono">{{ selectedDatabase }}.{{ selectedTable }}</div>
              <div class="muted" style="font-size: 12px">连接 {{ selectedConnection?.name ?? '—' }} · 元数据缓存 60 秒</div>
            </div>
            <div class="toolbar">
              <el-button size="small" :loading="columnsLoading || partitionsLoading || ddlLoading" @click="selectTable(selectedTable)">
                重新加载元数据
              </el-button>
            </div>
          </div>

          <el-tabs v-model="detailTab">
            <el-tab-pane name="columns">
              <template #label>列（{{ columns.length }}）</template>
              <div v-if="columnsError" class="hint-box danger">
                {{ columnsError }}
                <el-button link type="primary" @click="loadColumns">重试</el-button>
              </div>
              <el-table v-else v-loading="columnsLoading" :data="columns" border size="small" :empty-text="'暂无列信息'">
                <el-table-column type="index" label="#" width="56" />
                <el-table-column prop="name" label="列名" min-width="160">
                  <template #default="scope"><span class="mono">{{ scope.row.name }}</span></template>
                </el-table-column>
                <el-table-column prop="type" label="类型" min-width="150">
                  <template #default="scope"><span class="mono">{{ scope.row.type }}</span></template>
                </el-table-column>
                <el-table-column label="注释" min-width="180">
                  <template #default="scope">{{ scope.row.comment || '—' }}</template>
                </el-table-column>
              </el-table>
            </el-tab-pane>

            <el-tab-pane name="partitions">
              <template #label>分区（{{ partitions.length }}）</template>
              <div v-if="partitionsError" class="hint-box danger">
                {{ partitionsError }}
                <el-button link type="primary" @click="loadPartitions">重试</el-button>
              </div>
              <div v-else v-loading="partitionsLoading" class="partition-box">
                <div v-if="!partitionsLoading && partitions.length === 0" class="muted empty-box">该表没有分区或暂无分区信息</div>
                <el-tag v-for="part in partitions" :key="part" class="partition-tag mono" type="info" effect="plain">{{ part }}</el-tag>
              </div>
            </el-tab-pane>

            <el-tab-pane name="ddl">
              <template #label>DDL</template>
              <div v-if="ddlError" class="hint-box danger">
                {{ ddlError }}
                <el-button link type="primary" @click="loadDdl">重试</el-button>
              </div>
              <pre v-else v-loading="ddlLoading" class="code-block ddl-code">{{ ddl?.ddl || '（暂无 DDL）' }}</pre>
            </el-tab-pane>
          </el-tabs>

          <div class="sample-panel">
            <div class="sample-head">
              <div class="panel-title" style="margin: 0">
                <span>数据采样</span>
              </div>
              <div class="toolbar">
                <span class="muted" style="font-size: 12px">行数</span>
                <el-input-number v-model="sampleLimit" :min="1" :max="500" size="small" style="width: 120px" />
                <el-button
                  v-if="canSample"
                  type="primary"
                  size="small"
                  :loading="sampleSubmitting || sampleActive"
                  :disabled="sampleActive"
                  @click="submitSample"
                >
                  提交采样
                </el-button>
              </div>
            </div>

            <div v-if="sampleError" class="hint-box danger" style="margin-top: 8px">{{ sampleError }}</div>

            <div v-if="sampleInfo && sampleTask" class="sample-status" style="margin-top: 10px">
              <div class="sample-status-line">
                <span>采样任务</span>
                <el-link type="primary" :underline="false" class="mono" @click="openSampleTask">#{{ sampleTask.id }}</el-link>
                <StatusTag :status="sampleTask.status" kind="task" size="small" />
                <span v-if="sampleTask.waitReason" class="wait-text">
                  等待原因：{{ waitReasonLabel(sampleTask.waitReason) }}
                </span>
                <span class="spacer" />
                <el-button size="small" @click="openSampleTask">在执行详情中查看</el-button>
              </div>
              <div v-if="sampleTask.errorCode || sampleTask.errorMessage" class="hint-box danger" style="margin-top: 8px">
                {{ errorCodeLabel(sampleTask.errorCode) }}：{{ sampleTask.errorMessage || '—' }}
              </div>
              <div v-else-if="sampleActive" class="muted" style="font-size: 12px; margin-top: 6px">
                采样任务正在排队/执行中，每 1.5 秒自动刷新状态…
              </div>
              <template v-else-if="sampleStatusText === 'SUCCESS'">
                <div v-if="sampleResultError" class="hint-box danger" style="margin-top: 8px">
                  {{ sampleResultError }}
                  <el-button link type="primary" @click="loadSampleResult(sampleInfo.taskId)">重试</el-button>
                </div>
                <ResultTable
                  v-else
                  :columns="sampleResult?.columns ?? []"
                  :rows="sampleResult?.rows ?? []"
                  :row-count="sampleResult?.rowCount ?? 0"
                  :truncated="sampleResult?.truncated ?? false"
                  :preview-truncated="sampleResult?.previewTruncated ?? false"
                  :row-limit="sampleResult?.rowLimit ?? 0"
                  :byte-limit="sampleResult?.byteLimit ?? 0"
                  :loading="sampleResultLoading"
                  empty-text="采样查询成功，但没有返回数据行"
                  style="margin-top: 10px"
                />
              </template>
              <div v-else class="hint-box warn" style="margin-top: 8px">
                采样任务已结束但未成功（状态 {{ sampleTask.status }}），无结果表格；请查看执行详情中的错误信息。
              </div>
            </div>
          </div>
        </template>
        <div v-else class="empty-detail">
          <el-empty description="请选择左侧的数据库与表，查看列 / 分区 / DDL 并发起采样" :image-size="80" />
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.catalog-grid {
  display: grid;
  grid-template-columns: 230px 240px 1fr;
  gap: 14px;
  align-items: start;
}

.list-panel {
  padding: 12px;
  min-height: 420px;
}

.list-box {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-height: 560px;
  overflow: auto;
  min-height: 120px;
}

.list-item {
  padding: 6px 8px;
  border-radius: 4px;
  cursor: pointer;
  font-size: 12.5px;
  border: 1px solid transparent;
  word-break: break-all;
  transition: background 0.12s ease, border-color 0.12s ease;
}

.list-item:hover {
  background: var(--dwm-panel-alt);
}

.list-item.active {
  background: var(--dwm-primary-soft);
  border-color: var(--dwm-primary);
  color: var(--dwm-primary);
  font-weight: 700;
}

.empty-box {
  padding: 16px 6px;
  font-size: 12.5px;
  line-height: 1.7;
}

.error-box {
  font-size: 12.5px;
}

.detail-panel {
  min-width: 0;
}

.detail-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}

.detail-title {
  font-size: 16px;
  font-weight: 700;
}

.partition-box {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-height: 60px;
  padding: 4px 0;
}

.partition-tag {
  margin: 0;
}

.ddl-code {
  max-height: 300px;
  white-space: pre-wrap;
}

.sample-panel {
  margin-top: 14px;
  border-top: 1px dashed var(--dwm-border-strong);
  padding-top: 12px;
}

.sample-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}

.sample-status {
  border: 1px solid var(--dwm-border);
  border-radius: 5px;
  padding: 10px 12px;
  background: var(--dwm-panel-alt);
}

.sample-status-line {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  font-size: 13px;
}

.wait-text {
  color: #a63c12;
  font-weight: 600;
  font-size: 12.5px;
}

.empty-detail {
  padding: 60px 0;
}
</style>
