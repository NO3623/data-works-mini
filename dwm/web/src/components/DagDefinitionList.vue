<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { ConnectionView, DagView, HqlScript } from '@/types/api'
import * as dagApi from '@/api/dag'
import * as repoApi from '@/api/repositories'
import DagEditorDialog from '@/components/DagEditorDialog.vue'
import { describeError } from '@/utils/http'
import { failurePolicyLabel } from '@/utils/labels'
import { formatTime } from '@/utils/format'

const props = defineProps<{
  teamId: number
  projectId: number
  repositoryId: number
  canEdit: boolean
  connections: ConnectionView[]
}>()

const router = useRouter()

const dags = ref<DagView[]>([])
const scripts = ref<HqlScript[]>([])
const loading = ref(false)
const loadError = ref('')
const busyId = ref<number | null>(null)

const editorVisible = ref(false)
const editingDag = ref<DagView | null>(null)

onMounted(async () => {
  await reload()
})

async function reload(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const [dagList, scriptList] = await Promise.all([
      dagApi.listDags(props.teamId, props.projectId, props.repositoryId),
      repoApi.listScripts(props.teamId, props.projectId, props.repositoryId).catch(() => [] as HqlScript[]),
    ])
    dags.value = dagList
    scripts.value = scriptList
  } catch (error) {
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  editingDag.value = null
  editorVisible.value = true
}

function openEdit(dag: DagView): void {
  editingDag.value = dag
  editorVisible.value = true
}

async function handleSaved(): Promise<void> {
  await reload()
}

async function toggleEnabled(dag: DagView): Promise<void> {
  const next = !dag.enabled
  if (!next) {
    try {
      await ElMessageBox.confirm(
        `确认停用作业 DAG「${dag.name}」？停用后不能触发新运行（已有活跃运行不受影响），重新启用后才能再次触发。`,
        '停用作业 DAG',
        { confirmButtonText: '确认停用', cancelButtonText: '取消', type: 'warning' },
      )
    } catch {
      return
    }
  }
  busyId.value = dag.id
  try {
    await dagApi.patchDag(props.teamId, props.projectId, props.repositoryId, dag.id, { enabled: next })
    ElMessage.success(next ? '作业 DAG 已启用' : '作业 DAG 已停用')
    await reload()
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    busyId.value = null
  }
}

async function trigger(dag: DagView): Promise<void> {
  if (!dag.enabled) {
    ElMessage.warning('作业 DAG 已停用，不能触发运行')
    return
  }
  try {
    await ElMessageBox.confirm(
      `确认触发作业 DAG「${dag.name}」（当前版本 v${dag.version}，失败策略：${failurePolicyLabel(dag.failurePolicy)}）？同一 DAG 同时只允许一个活跃运行。`,
      '触发 DAG 运行',
      { confirmButtonText: '触发运行', cancelButtonText: '取消', type: 'info' },
    )
  } catch {
    return
  }
  busyId.value = dag.id
  try {
    const run = await dagApi.triggerDagRun(props.teamId, dag.id)
    ElMessage.success(`已触发运行 #${run.id}`)
    await router.push(`/dag-runs/${run.id}`)
  } catch (error) {
    if (error instanceof Error && 'code' in error && (error as { code?: string }).code === 'DAG_RUN_ACTIVE') {
      const data = (error as { data?: { existingRunId?: number } }).data
      const existingId = data?.existingRunId
      ElMessage.error(
        existingId
          ? `该作业 DAG 已有活跃运行 #${existingId}，请先等待结束或取消后再触发`
          : '该作业 DAG 已有活跃运行，请先等待结束或取消后再触发',
      )
    } else {
      ElMessage.error(describeError(error))
    }
  } finally {
    busyId.value = null
  }
}

async function remove(dag: DagView): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认删除作业 DAG「${dag.name}」？若该 DAG 存在历史运行将执行软删除（保留运行记录），否则物理删除定义。`,
      '删除作业 DAG',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  busyId.value = dag.id
  try {
    await dagApi.deleteDag(props.teamId, props.projectId, props.repositoryId, dag.id)
    ElMessage.success('作业 DAG 已删除')
    await reload()
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    busyId.value = null
  }
}

function viewRuns(dag: DagView): void {
  void router.push({ path: '/dag-runs', query: { dagId: String(dag.id) } })
}

const scriptName = computed(() => {
  const map: Record<number, string> = {}
  for (const script of scripts.value) map[script.id] = script.name
  return map
})

function nodeSummary(dag: DagView): string {
  return dag.nodes
    .map((node) => (node.scriptId ? `${node.name}←${scriptName.value[node.scriptId] ?? `脚本#${node.scriptId}`}` : node.name))
    .join('、')
}
</script>

<template>
  <div class="panel">
    <div class="panel-title">
      <span>作业 DAG 定义 <span class="sub">共 {{ dags.length }} 个</span></span>
      <div class="toolbar">
        <el-button size="small" :loading="loading" @click="reload">刷新</el-button>
        <el-button v-if="canEdit" size="small" type="primary" @click="openCreate">新建作业 DAG</el-button>
      </div>
    </div>

    <div v-if="loadError" class="hint-box danger">
      {{ loadError }}
      <el-button link type="primary" @click="reload">重试</el-button>
    </div>

    <el-table
      v-loading="loading"
      :data="dags"
      border
      size="small"
      :empty-text="canEdit ? '暂无作业 DAG，点击「新建作业 DAG」开始编排' : '暂无作业 DAG'"
    >
      <el-table-column label="作业 DAG" min-width="200">
        <template #default="scope">
          <div style="font-weight: 600">{{ scope.row.name }}</div>
          <div class="muted" style="font-size: 12px">ID {{ scope.row.id }} · 版本 v{{ scope.row.version }}</div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="86">
        <template #default="scope">
          <el-tag :type="scope.row.enabled ? 'success' : 'info'" size="small" effect="plain">
            {{ scope.row.enabled ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="失败策略" min-width="210">
        <template #default="scope">{{ failurePolicyLabel(scope.row.failurePolicy) }}</template>
      </el-table-column>
      <el-table-column label="节点 / 依赖" width="104" align="center">
        <template #default="scope">{{ scope.row.nodes.length }} / {{ scope.row.edges.length }}</template>
      </el-table-column>
      <el-table-column label="maxParallel" width="100" align="center">
        <template #default="scope">{{ scope.row.maxParallel }}</template>
      </el-table-column>
      <el-table-column label="超时" width="90" align="center">
        <template #default="scope">{{ scope.row.timeoutSec ? `${scope.row.timeoutSec}s` : '—' }}</template>
      </el-table-column>
      <el-table-column label="节点概览" min-width="240">
        <template #default="scope">
          <span class="secondary" style="font-size: 12px">{{ nodeSummary(scope.row) || '—' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="更新时间" width="150">
        <template #default="scope">{{ formatTime(scope.row.updatedAt) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="320" fixed="right">
        <template #default="scope">
          <div class="table-actions">
            <el-button
              v-if="canEdit"
              size="small"
              type="primary"
              :disabled="!scope.row.enabled"
              :loading="busyId === scope.row.id"
              @click="trigger(scope.row)"
            >
              触发运行
            </el-button>
            <el-button v-if="canEdit" size="small" @click="openEdit(scope.row)">编辑</el-button>
            <el-button v-if="canEdit" size="small" :loading="busyId === scope.row.id" @click="toggleEnabled(scope.row)">
              {{ scope.row.enabled ? '停用' : '启用' }}
            </el-button>
            <el-button size="small" @click="viewRuns(scope.row)">运行记录</el-button>
            <el-button v-if="canEdit" size="small" type="danger" plain :loading="busyId === scope.row.id" @click="remove(scope.row)">
              删除
            </el-button>
          </div>
        </template>
      </el-table-column>
    </el-table>

    <div class="hint-box info" style="margin-top: 10px">
      本页仅管理「执行前依赖」的作业 DAG：节点按依赖关系在单次 DAG 运行内依次执行，仅支持手动触发运行。节点可引用当前团队代码库中的 HQL
      脚本或内联 SQL；每个节点必须指定执行连接。触发运行后可查看拓扑图、时间线、重跑与节点级操作。
    </div>

    <DagEditorDialog
      v-model="editorVisible"
      :team-id="teamId"
      :project-id="projectId"
      :repository-id="repositoryId"
      :dag="editingDag"
      :scripts="scripts"
      :connections="connections"
      @saved="handleSaved"
    />
  </div>
</template>
