<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { ConnectionView, Project, Repository } from '@/types/api'
import * as repoApi from '@/api/repositories'
import { describeError, nonEmptyCounts } from '@/utils/http'

const props = defineProps<{
  teamId: number
  projectId: number
  canEdit: boolean
  canForce: boolean
  connections: ConnectionView[]
  projects: Project[]
  /** 从项目页嵌入时隐藏项目切换；代码库全局页会传入全部项目做筛选 */
}>()

const router = useRouter()

const items = ref<Repository[]>([])
const loading = ref(false)
const loadError = ref('')

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const editingId = ref<number | null>(null)
const saving = ref(false)
const formError = ref('')
const form = reactive({
  name: '',
  description: '',
  defaultConnectionId: '' as string,
})

const busyId = ref<number | null>(null)

const copyVisible = ref(false)
const copying = ref(false)
const copyError = ref('')
const copySource = ref<Repository | null>(null)
const copyForm = reactive({ targetProjectId: '' as string, name: '' })

const restoreVisible = ref(false)
const restoring = ref(false)
const restoreError = ref('')
const restoreForm = reactive({ repositoryId: '' })

const connectionName = computed(() => {
  const map: Record<number, string> = {}
  for (const item of props.connections) map[item.id] = item.name
  return map
})

onMounted(async () => {
  await reload()
})

async function reload(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    items.value = await repoApi.listRepositories(props.teamId, props.projectId)
  } catch (error) {
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  dialogMode.value = 'create'
  editingId.value = null
  form.name = ''
  form.description = ''
  form.defaultConnectionId = ''
  formError.value = ''
  dialogVisible.value = true
}

function openEdit(item: Repository): void {
  dialogMode.value = 'edit'
  editingId.value = item.id
  form.name = item.name
  form.description = item.description ?? ''
  form.defaultConnectionId = item.defaultConnectionId !== null ? String(item.defaultConnectionId) : ''
  formError.value = ''
  dialogVisible.value = true
}

async function submit(): Promise<void> {
  formError.value = ''
  const name = form.name.trim()
  if (!name) {
    formError.value = '请填写代码库名称'
    return
  }
  const defaultConnectionId = form.defaultConnectionId === '' ? null : Number(form.defaultConnectionId)
  saving.value = true
  try {
    if (dialogMode.value === 'create') {
      const created = await repoApi.createRepository(props.teamId, props.projectId, {
        name,
        description: form.description.trim() || undefined,
        defaultConnectionId,
      })
      dialogVisible.value = false
      ElMessage.success('代码库已创建')
      await reload()
      await router.push(`/repositories/${created.id}`)
    } else if (editingId.value !== null) {
      await repoApi.updateRepository(props.teamId, props.projectId, editingId.value, {
        name,
        description: form.description.trim(),
        defaultConnectionId,
      })
      dialogVisible.value = false
      ElMessage.success('代码库已更新')
      await reload()
    }
  } catch (error) {
    formError.value = describeError(error)
  } finally {
    saving.value = false
  }
}

async function softDelete(item: Repository): Promise<void> {
  try {
    await ElMessageBox.confirm(
      `确认软删除代码库「${item.name}」？软删除仅标记删除时间，30 天内可由开发者通过恢复接口按代码库 ID 恢复；非空代码库会拒绝软删除。`,
      '软删除代码库',
      { confirmButtonText: '确认软删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  busyId.value = item.id
  try {
    await repoApi.deleteRepository(props.teamId, props.projectId, item.id)
    ElMessage.success('代码库已软删除')
    await reload()
  } catch (error) {
    const counts = nonEmptyCounts(error)
    if (counts) {
      ElMessage.warning(
        `代码库非空，不能软删除：脚本 ${counts.scripts ?? '?'} 个、样例 ${counts.samples ?? '?'} 个、DAG ${counts.dags ?? '?'} 个`,
      )
    } else {
      ElMessage.error(describeError(error))
    }
  } finally {
    busyId.value = null
  }
}

/** 强制删除：先调用软删除以获取 409 响应里的脚本/样例/DAG 数量，再二次确认物理删除平台记录。 */
async function forceDelete(item: Repository): Promise<void> {
  busyId.value = item.id
  let countsText = ''
  let counts: { scripts?: number; samples?: number; dags?: number } | null = null
  try {
    await repoApi.deleteRepository(props.teamId, props.projectId, item.id)
    // 代码库为空，软删除已成功，无需强制删除
    ElMessage.success('代码库为空，已执行软删除（未执行强制删除）')
    await reload()
    return
  } catch (error) {
    counts = nonEmptyCounts(error)
    if (counts) {
      countsText = `脚本 ${counts.scripts ?? '?'} 个、样例 ${counts.samples ?? '?'} 个、作业 DAG ${counts.dags ?? '?'} 个`
    } else if (error instanceof Error) {
      busyId.value = null
      ElMessage.error(describeError(error))
      return
    }
  } finally {
    busyId.value = null
  }

  try {
    await ElMessageBox.confirm(
      `代码库「${item.name}」当前包含：${countsText || '若干内容'}。强制删除会从平台数据库物理删除该代码库及其脚本（含版本）、表元数据、样例、作业 DAG 与运行记录，` +
        '不会删除 Hive 上的库表数据，删除后不可恢复，且会记录 WARN 审计。确认强制删除？',
      '强制删除代码库（危险操作）',
      {
        confirmButtonText: '确认强制删除',
        cancelButtonText: '取消',
        type: 'error',
        confirmButtonClass: 'el-button--danger',
      },
    )
  } catch {
    return
  }

  busyId.value = item.id
  try {
    await repoApi.forceDeleteRepository(props.teamId, props.projectId, item.id)
    ElMessage.success('代码库已强制删除（仅删除平台记录，已记录审计）')
    await reload()
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    busyId.value = null
  }
}

function openCopy(item: Repository): void {
  copySource.value = item
  copyForm.targetProjectId = String(props.projectId)
  copyForm.name = `${item.name}-copy`
  copyError.value = ''
  copyVisible.value = true
}

async function submitCopy(): Promise<void> {
  if (!copySource.value) return
  copyError.value = ''
  const targetProjectId = Number(copyForm.targetProjectId)
  if (!Number.isInteger(targetProjectId) || targetProjectId <= 0) {
    copyError.value = '请选择目标项目'
    return
  }
  copying.value = true
  try {
    const created = await repoApi.copyRepository(props.teamId, copySource.value.id, {
      targetProjectId,
      name: copyForm.name.trim() || undefined,
    })
    copyVisible.value = false
    ElMessage.success(`代码库已复制为「${created.name}」（目标项目 ID ${created.projectId}）`)
    if (created.projectId === props.projectId) await reload()
  } catch (error) {
    copyError.value = describeError(error)
  } finally {
    copying.value = false
  }
}

function openRestore(): void {
  restoreForm.repositoryId = ''
  restoreError.value = ''
  restoreVisible.value = true
}

async function submitRestore(): Promise<void> {
  restoreError.value = ''
  const repositoryId = Number(restoreForm.repositoryId)
  if (!Number.isInteger(repositoryId) || repositoryId <= 0) {
    restoreError.value = '请输入要恢复的代码库 ID（正整数）'
    return
  }
  restoring.value = true
  try {
    await repoApi.restoreRepository(props.teamId, props.projectId, repositoryId)
    restoreVisible.value = false
    ElMessage.success(`代码库 #${repositoryId} 已恢复`)
    await reload()
  } catch (error) {
    restoreError.value = describeError(error)
  } finally {
    restoring.value = false
  }
}

function openRepo(item: Repository): void {
  void router.push(`/repositories/${item.id}`)
}
</script>

<template>
  <div class="repo-panel">
    <div class="panel">
      <div class="panel-title">
        <span>代码库列表 <span class="sub">共 {{ items.length }} 个</span></span>
        <div class="toolbar">
          <el-button v-if="canEdit" size="small" @click="openRestore">恢复已删除代码库</el-button>
          <el-button v-if="canEdit" size="small" type="primary" @click="openCreate">新建代码库</el-button>
        </div>
      </div>

      <div v-if="loadError" class="hint-box danger">
        {{ loadError }}
        <el-button link type="primary" @click="reload">重试</el-button>
      </div>

      <el-table
        v-loading="loading"
        :data="items"
        border
        size="small"
        :empty-text="canEdit ? '暂无代码库，点击「新建代码库」开始' : '暂无代码库'"
      >
        <el-table-column prop="id" label="ID" width="64" />
        <el-table-column label="代码库" min-width="190">
          <template #default="scope">
            <el-link type="primary" :underline="false" style="font-weight: 600" @click="openRepo(scope.row)">
              {{ scope.row.name }}
            </el-link>
            <div class="muted pre-wrap" style="font-size: 12px">{{ scope.row.description || '暂无描述' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="默认连接" width="160">
          <template #default="scope">
            <span v-if="scope.row.defaultConnectionId">
              {{ connectionName[scope.row.defaultConnectionId] ?? `连接 #${scope.row.defaultConnectionId}` }}
            </span>
            <span v-else class="muted">未设置</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="scope">
            <el-tag v-if="scope.row.deletedAt" type="info" size="small">已删除</el-tag>
            <el-tag v-else type="success" size="small" effect="plain">正常</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="330" fixed="right">
          <template #default="scope">
            <div class="table-actions">
              <el-button size="small" type="primary" plain @click="openRepo(scope.row)">打开</el-button>
              <template v-if="canEdit">
                <el-button size="small" @click="openEdit(scope.row)">编辑</el-button>
                <el-button size="small" @click="openCopy(scope.row)">复制</el-button>
                <el-button size="small" type="warning" plain :loading="busyId === scope.row.id" @click="softDelete(scope.row)">
                  软删除
                </el-button>
              </template>
              <el-button
                v-if="canForce"
                size="small"
                type="danger"
                :loading="busyId === scope.row.id"
                @click="forceDelete(scope.row)"
              >
                强制删除
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <div class="hint-box info" style="margin-top: 10px">
        软删除：空代码库可软删除，30 天内可按代码库 ID 恢复。强制删除（仅 OWNER）：仅物理删除平台记录（脚本、元数据、样例、作业 DAG），不会删除
        Hive 上的库表数据，需二次确认。后端列表接口只返回未删除的代码库，因此「恢复已删除代码库」需手动输入代码库 ID。
      </div>
    </div>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogMode === 'create' ? '新建代码库' : '编辑代码库'"
      width="520px"
      :close-on-click-modal="false"
    >
      <form class="dialog-form" @submit.prevent="submit">
        <label class="field">
          <span>代码库名称 <em>*</em></span>
          <el-input v-model="form.name" maxlength="128" placeholder="例如：销售日报代码库" />
        </label>
        <label class="field">
          <span>描述</span>
          <el-input v-model="form.description" type="textarea" :rows="3" placeholder="可选" />
        </label>
        <label class="field">
          <span>默认连接</span>
          <el-select v-model="form.defaultConnectionId" clearable placeholder="不设置（执行时需显式指定连接）" style="width: 100%">
            <el-option
              v-for="conn in connections"
              :key="conn.id"
              :label="`${conn.name}（${conn.clusterRef}）${conn.enabled ? '' : ' · 已停用'}`"
              :value="String(conn.id)"
            />
          </el-select>
          <span class="field-tip">提交 HQL 执行时未指定连接则使用默认连接；作业 DAG 节点需显式指定连接</span>
        </label>
        <div v-if="formError" class="hint-box danger">{{ formError }}</div>
      </form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">
          {{ dialogMode === 'create' ? '创建并打开' : '保存' }}
        </el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="copyVisible" title="复制代码库" width="500px" :close-on-click-modal="false">
      <form class="dialog-form" @submit.prevent="submitCopy">
        <div class="hint-box info">
          复制源：<strong>{{ copySource?.name }}</strong>。将复制脚本（含当前版本内容）、表元数据与作业 DAG 到同团队的目标项目；不会复制样例与运行记录。
        </div>
        <label class="field">
          <span>目标项目 <em>*</em></span>
          <el-select v-model="copyForm.targetProjectId" style="width: 100%">
            <el-option v-for="proj in projects" :key="proj.id" :label="`${proj.name}（${proj.code}）`" :value="String(proj.id)" />
          </el-select>
        </label>
        <label class="field">
          <span>新代码库名称（可选）</span>
          <el-input v-model="copyForm.name" placeholder="留空自动命名为 原名-copy" maxlength="128" />
        </label>
        <div v-if="copyError" class="hint-box danger">{{ copyError }}</div>
      </form>
      <template #footer>
        <el-button @click="copyVisible = false">取消</el-button>
        <el-button type="primary" :loading="copying" @click="submitCopy">确认复制</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="restoreVisible" title="恢复已删除代码库" width="460px" :close-on-click-modal="false">
      <form class="dialog-form" @submit.prevent="submitRestore">
        <div class="hint-box info">
          后端列表接口不返回已软删除的代码库；请输入要恢复的代码库 ID（须属于当前项目且删除时间在 30 天内）。
        </div>
        <label class="field">
          <span>代码库 ID <em>*</em></span>
          <el-input v-model="restoreForm.repositoryId" placeholder="正整数，如 12" />
        </label>
        <div v-if="restoreError" class="hint-box danger">{{ restoreError }}</div>
      </form>
      <template #footer>
        <el-button @click="restoreVisible = false">取消</el-button>
        <el-button type="primary" :loading="restoring" @click="submitRestore">确认恢复</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.dialog-form {
  display: flex;
  flex-direction: column;
  gap: 13px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 5px;
  font-size: 13px;
  color: var(--dwm-text-secondary);
}

.field em {
  color: #dc2626;
  font-style: normal;
}

.field-tip {
  font-size: 12px;
  color: var(--dwm-text-muted);
}
</style>
