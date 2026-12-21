<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type {
  ConnectionView,
  HqlScript,
  RepoSample,
  RepoTableMeta,
  Repository,
  ScriptDiff,
} from '@/types/api'
import * as projectApi from '@/api/projects'
import * as repoApi from '@/api/repositories'
import * as connectionApi from '@/api/connections'
import SqlEditor from '@/components/SqlEditor.vue'
import DagDefinitionList from '@/components/DagDefinitionList.vue'
import PageGuide from '@/components/PageGuide.vue'
import { useTeamStore } from '@/stores/team'
import { describeError } from '@/utils/http'

const route = useRoute()
const router = useRouter()
const teamStore = useTeamStore()

const teamId = computed(() => teamStore.currentTeamId ?? 0)
const repositoryId = computed(() => Number(route.params.repositoryId))
const canEdit = computed(() => teamStore.can('DEVELOPER'))
const canRun = computed(() => teamStore.can('DEVELOPER'))

const projectId = ref<number | null>(null)
const repository = ref<Repository | null>(null)
const connections = ref<ConnectionView[]>([])
const loading = ref(false)
const loadError = ref('')
const activeTab = ref<'scripts' | 'meta' | 'dags'>('scripts')

/* ------------------------------- 脚本 ------------------------------- */
const scripts = ref<HqlScript[]>([])
const scriptsLoading = ref(false)
const selectedScriptId = ref<number | null>(null)
const editorContent = ref('')
const savedContent = ref('')
const editorVersionNo = ref(0)
const editorLoading = ref(false)
const editorError = ref('')
const savingVersion = ref(false)

const versionViewNo = ref(1)
const versionContent = ref('')
const versionLoading = ref(false)
const rollingBack = ref(false)
const diffFrom = ref(1)
const diffTo = ref(1)
const diffLoading = ref(false)
const diffResult = ref<ScriptDiff | null>(null)
const diffError = ref('')

const scriptDialogVisible = ref(false)
const scriptDialogMode = ref<'create' | 'edit'>('create')
const scriptSaving = ref(false)
const scriptFormError = ref('')
const scriptForm = reactive({
  name: '',
  description: '',
  defaultDb: '',
  timeoutSec: 600,
  enabled: true,
  content: '',
})

/* ----------------------------- 元数据 / 样例 ----------------------------- */
const tableMeta = ref<RepoTableMeta[]>([])
const samples = ref<RepoSample[]>([])
const metaLoading = ref(false)
const metaError = ref('')
const refreshingId = ref<string | null>(null)

const selectedScript = computed(() => scripts.value.find((s) => s.id === selectedScriptId.value) ?? null)
const scriptDirty = computed(() => editorContent.value !== savedContent.value)
const versionOptions = computed(() => {
  const max = selectedScript.value?.currentVersion ?? 0
  const list: number[] = []
  for (let i = max; i >= 1; i -= 1) list.push(i)
  return list
})
const connectionName = computed(() => {
  const map: Record<number, string> = {}
  for (const conn of connections.value) map[conn.id] = conn.name
  return map
})

const guideLead = computed(() => {
  if (!repository.value) return '代码库内管理 HQL 脚本、表元数据与数据样例、作业 DAG 定义。'
  const conn = repository.value.defaultConnectionId
    ? connectionName.value[repository.value.defaultConnectionId] ?? `#${repository.value.defaultConnectionId}`
    : '未设置'
  return `${repository.value.description || '暂无描述'} · 默认连接：${conn}`
})

const guidePoints = [
  {
    term: '脚本版本',
    desc: '脚本内容通过「保存为新版本」持久化；回滚会以旧版本内容生成新版本，不删除历史；可在版本区查看任意版本或做 Diff 对比。',
  },
  {
    term: '写入与幂等',
    desc: 'INSERT INTO 属于追加写入，重复执行可能产生重复数据，请确保幂等；DROP DATABASE ... CASCADE 属于危险 DDL，仅平台 ADMIN 可执行且需显式确认。',
  },
  {
    term: '元数据与样例',
    desc: '表元数据与数据样例为代码库内已沉淀的只读记录；「刷新」调用后端刷新接口（当前为占位实现，返回 supported=false 与说明）；新增采样请到「集群数据查询」页，采样走共享执行队列。',
  },
  {
    term: '作业 DAG',
    desc: '作业 DAG 归属于代码库，节点按执行前依赖在单次运行内依次执行，仅支持手动触发运行。',
  },
]

onMounted(async () => {
  await resolveRepository()
})

async function resolveRepository(): Promise<void> {
  if (!teamId.value || !Number.isInteger(repositoryId.value) || repositoryId.value <= 0) {
    loadError.value = '无效的代码库 ID'
    return
  }
  loading.value = true
  loadError.value = ''
  try {
    const queryProjectId = Number(route.query.projectId)
    let resolvedProjectId: number | null = null
    let repo: Repository | null = null
    if (Number.isInteger(queryProjectId) && queryProjectId > 0) {
      try {
        repo = await repoApi.getRepository(teamId.value, queryProjectId, repositoryId.value)
        resolvedProjectId = queryProjectId
      } catch {
        repo = null
      }
    }
    if (!repo) {
      const projects = await projectApi.listProjects(teamId.value)
      for (const project of projects) {
        const list = await repoApi.listRepositories(teamId.value, project.id)
        const found = list.find((item) => item.id === repositoryId.value)
        if (found) {
          repo = found
          resolvedProjectId = project.id
          break
        }
      }
    }
    if (!repo || resolvedProjectId === null) {
      loadError.value = '代码库不存在，或已被软删除/强制删除；已软删除的代码库可在所属项目页按代码库 ID 恢复。'
      return
    }
    projectId.value = resolvedProjectId
    repository.value = repo
    connections.value = await connectionApi.listConnections(teamId.value).catch(() => [] as ConnectionView[])
    await Promise.all([loadScripts(), loadMetaAndSamples()])
  } catch (error) {
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

/* ------------------------------- 脚本逻辑 ------------------------------- */

async function loadScripts(keepSelection = true): Promise<void> {
  if (projectId.value === null) return
  scriptsLoading.value = true
  try {
    const list = await repoApi.listScripts(teamId.value, projectId.value, repositoryId.value)
    scripts.value = list
    if (keepSelection && selectedScriptId.value !== null && list.some((s) => s.id === selectedScriptId.value)) {
      return
    }
    if (list.length > 0) {
      await selectScript(list[0])
    } else {
      selectedScriptId.value = null
      editorContent.value = ''
      savedContent.value = ''
      versionContent.value = ''
      diffResult.value = null
      editorVersionNo.value = 0
    }
  } catch (error) {
    editorError.value = describeError(error)
  } finally {
    scriptsLoading.value = false
  }
}

async function selectScript(script: HqlScript): Promise<void> {
  selectedScriptId.value = script.id
  editorError.value = ''
  diffError.value = ''
  diffResult.value = null
  const current = Math.max(1, script.currentVersion || 1)
  versionViewNo.value = current
  diffTo.value = current
  diffFrom.value = Math.max(1, current - 1)
  await Promise.all([loadEditorContent(script.id, current), loadVersionContent(script.id, current)])
}

async function loadEditorContent(scriptId: number, versionNo: number): Promise<void> {
  if (projectId.value === null) return
  editorLoading.value = true
  editorError.value = ''
  try {
    const version = await repoApi.getScriptVersion(teamId.value, projectId.value, repositoryId.value, scriptId, versionNo)
    if (selectedScriptId.value !== scriptId) return
    editorContent.value = version.content ?? ''
    savedContent.value = version.content ?? ''
    editorVersionNo.value = version.versionNo
  } catch (error) {
    editorError.value = describeError(error)
  } finally {
    editorLoading.value = false
  }
}

async function loadVersionContent(scriptId: number, versionNo: number): Promise<void> {
  if (projectId.value === null) return
  versionLoading.value = true
  try {
    const version = await repoApi.getScriptVersion(teamId.value, projectId.value, repositoryId.value, scriptId, versionNo)
    if (selectedScriptId.value !== scriptId) return
    versionContent.value = version.content ?? ''
  } catch (error) {
    versionContent.value = ''
    ElMessage.error(describeError(error))
  } finally {
    versionLoading.value = false
  }
}

async function handleVersionViewChange(versionNo: number): Promise<void> {
  if (selectedScriptId.value === null) return
  versionViewNo.value = versionNo
  await loadVersionContent(selectedScriptId.value, versionNo)
}

async function saveNewVersion(): Promise<void> {
  if (selectedScriptId.value === null || projectId.value === null) return
  if (!editorContent.value.trim()) {
    ElMessage.warning('脚本内容不能为空')
    return
  }
  savingVersion.value = true
  try {
    const version = await repoApi.saveScriptVersion(
      teamId.value,
      projectId.value,
      repositoryId.value,
      selectedScriptId.value,
      editorContent.value,
    )
    ElMessage.success(`已保存为版本 v${version.versionNo}`)
    savedContent.value = editorContent.value
    editorVersionNo.value = version.versionNo
    await loadScripts(true)
    versionViewNo.value = version.versionNo
    diffTo.value = version.versionNo
    diffFrom.value = Math.max(1, version.versionNo - 1)
    await loadVersionContent(selectedScriptId.value, version.versionNo)
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    savingVersion.value = false
  }
}

async function rollbackTo(versionNo: number): Promise<void> {
  if (selectedScriptId.value === null || projectId.value === null) return
  try {
    await ElMessageBox.confirm(
      `确认将脚本回滚到版本 v${versionNo}？回滚会以 v${versionNo} 的内容生成一个新版本（当前版本保留在历史中），并更新脚本当前版本。`,
      '回滚脚本版本',
      { confirmButtonText: '确认回滚', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  rollingBack.value = true
  try {
    const version = await repoApi.rollbackScript(
      teamId.value,
      projectId.value,
      repositoryId.value,
      selectedScriptId.value,
      versionNo,
    )
    ElMessage.success(`已回滚，生成新版本 v${version.versionNo}`)
    await loadScripts(true)
    const target = selectedScript.value
    if (target) {
      versionViewNo.value = version.versionNo
      editorVersionNo.value = version.versionNo
      editorContent.value = version.content ?? ''
      savedContent.value = version.content ?? ''
      await loadVersionContent(target.id, version.versionNo)
      diffTo.value = version.versionNo
      diffFrom.value = Math.max(1, version.versionNo - 1)
      diffResult.value = null
    }
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    rollingBack.value = false
  }
}

async function loadDiff(): Promise<void> {
  if (selectedScriptId.value === null || projectId.value === null) return
  if (diffFrom.value === diffTo.value) {
    diffError.value = '请选择两个不同的版本进行对比'
    return
  }
  diffLoading.value = true
  diffError.value = ''
  try {
    diffResult.value = await repoApi.diffScriptVersions(
      teamId.value,
      projectId.value,
      repositoryId.value,
      selectedScriptId.value,
      diffFrom.value,
      diffTo.value,
    )
  } catch (error) {
    diffError.value = describeError(error)
    diffResult.value = null
  } finally {
    diffLoading.value = false
  }
}

function openCreateScript(): void {
  scriptDialogMode.value = 'create'
  scriptForm.name = ''
  scriptForm.description = ''
  scriptForm.defaultDb = ''
  scriptForm.timeoutSec = 600
  scriptForm.enabled = true
  scriptForm.content = '-- 在此编写 HQL 脚本\n'
  scriptFormError.value = ''
  scriptDialogVisible.value = true
}

function openEditScript(script: HqlScript): void {
  scriptDialogMode.value = 'edit'
  scriptForm.name = script.name
  scriptForm.description = script.description ?? ''
  scriptForm.defaultDb = script.defaultDb ?? ''
  scriptForm.timeoutSec = script.timeoutSec
  scriptForm.enabled = script.enabled
  scriptForm.content = ''
  scriptFormError.value = ''
  scriptDialogVisible.value = true
}

async function submitScriptForm(): Promise<void> {
  if (projectId.value === null) return
  scriptFormError.value = ''
  const name = scriptForm.name.trim()
  if (!name) {
    scriptFormError.value = '请填写脚本名称'
    return
  }
  if (scriptDialogMode.value === 'create' && !scriptForm.content.trim()) {
    scriptFormError.value = '脚本初始内容不能为空'
    return
  }
  scriptSaving.value = true
  try {
    if (scriptDialogMode.value === 'create') {
      const created = await repoApi.createScript(teamId.value, projectId.value, repositoryId.value, {
        name,
        description: scriptForm.description.trim() || undefined,
        defaultDb: scriptForm.defaultDb.trim() || undefined,
        timeoutSec: scriptForm.timeoutSec,
        enabled: scriptForm.enabled,
        content: scriptForm.content,
      })
      scriptDialogVisible.value = false
      ElMessage.success('HQL 脚本已创建（初始内容为 v1）')
      await loadScripts(true)
      const target = scripts.value.find((s) => s.id === created.id)
      if (target) await selectScript(target)
    } else if (selectedScriptId.value !== null) {
      await repoApi.updateScript(teamId.value, projectId.value, repositoryId.value, selectedScriptId.value, {
        name,
        description: scriptForm.description.trim(),
        defaultDb: scriptForm.defaultDb.trim(),
        timeoutSec: scriptForm.timeoutSec,
        enabled: scriptForm.enabled,
      })
      scriptDialogVisible.value = false
      ElMessage.success('脚本信息已更新')
      await loadScripts(true)
    }
  } catch (error) {
    scriptFormError.value = describeError(error)
  } finally {
    scriptSaving.value = false
  }
}

function goExecute(): void {
  if (projectId.value === null || selectedScriptId.value === null) return
  void router.push({
    path: '/sql',
    query: {
      repositoryId: String(repositoryId.value),
      projectId: String(projectId.value),
      scriptId: String(selectedScriptId.value),
    },
  })
}

/* ----------------------------- 元数据 / 样例逻辑 ----------------------------- */

function parseColumns(meta: RepoTableMeta): string {
  try {
    const parsed: unknown = JSON.parse(meta.columns || '[]')
    if (Array.isArray(parsed)) {
      return parsed
        .map((col) => {
          if (col && typeof col === 'object') {
            const record = col as Record<string, unknown>
            return `${String(record.name ?? '?')} ${String(record.type ?? '')}`
          }
          return String(col)
        })
        .join('、')
    }
    return meta.columns || '—'
  } catch {
    return meta.columns || '—'
  }
}

function parsePartitions(meta: RepoTableMeta): string {
  try {
    const parsed: unknown = JSON.parse(meta.partitions || '[]')
    if (Array.isArray(parsed)) return parsed.map((item) => String(item)).join('、') || '—'
    return meta.partitions || '—'
  } catch {
    return meta.partitions || '—'
  }
}

function prettyJson(text: string): string {
  try {
    return JSON.stringify(JSON.parse(text), null, 2)
  } catch {
    return text || '—'
  }
}

async function loadMetaAndSamples(): Promise<void> {
  if (projectId.value === null) return
  metaLoading.value = true
  metaError.value = ''
  try {
    const [metaList, sampleList] = await Promise.all([
      repoApi.listTableMeta(teamId.value, projectId.value, repositoryId.value),
      repoApi.listRepoSamples(teamId.value, projectId.value, repositoryId.value),
    ])
    tableMeta.value = metaList
    samples.value = sampleList
  } catch (error) {
    metaError.value = describeError(error)
  } finally {
    metaLoading.value = false
  }
}

async function refreshMeta(meta: RepoTableMeta): Promise<void> {
  if (projectId.value === null) return
  refreshingId.value = `meta-${meta.id}`
  try {
    const result = await repoApi.refreshTableMeta(teamId.value, projectId.value, repositoryId.value, meta.id)
    if (result.supported) ElMessage.success(result.message || '元数据已刷新')
    else ElMessage.warning(result.message || '当前版本暂不支持刷新元数据')
    await loadMetaAndSamples()
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    refreshingId.value = null
  }
}

async function refreshSample(sample: RepoSample): Promise<void> {
  if (projectId.value === null) return
  refreshingId.value = `sample-${sample.id}`
  try {
    const result = await repoApi.refreshRepoSample(teamId.value, projectId.value, repositoryId.value, sample.id)
    if (result.supported) ElMessage.success(result.message || '样例已刷新')
    else ElMessage.warning(result.message || '当前版本暂不支持刷新样例')
    await loadMetaAndSamples()
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    refreshingId.value = null
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="breadcrumb">
          <el-link :underline="false" @click="router.push('/repositories')">代码库</el-link>
          <span v-if="projectId">/</span>
          <el-link v-if="projectId" :underline="false" @click="router.push(`/projects/${projectId}`)">所属项目</el-link>
        </div>
        <div class="page-eyebrow" style="margin-top: 6px">03 / 研发资产 · REPOSITORY</div>
        <h1 class="page-title">
          {{ repository?.name ?? '代码库详情' }}
          <span v-if="repository" class="title-sub">ID {{ repository.id }}</span>
        </h1>
      </div>
      <div class="page-actions">
        <el-button :loading="loading" @click="resolveRepository">刷新</el-button>
        <el-button v-if="repository && projectId" @click="router.push(`/projects/${projectId}`)">返回项目</el-button>
        <el-button v-if="repository && canRun" type="primary" @click="router.push({ path: '/sql', query: { repositoryId: String(repositoryId) } })">
          打开 HQL 执行页
        </el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="loadError" class="hint-box danger">
      {{ loadError }}
      <el-button link type="primary" @click="resolveRepository">重试</el-button>
    </div>

    <div v-if="repository && projectId !== null" v-loading="loading" class="panel" style="padding-bottom: 8px">
      <el-tabs v-model="activeTab">
        <el-tab-pane name="scripts">
          <template #label>HQL 脚本（{{ scripts.length }}）</template>
        </el-tab-pane>
        <el-tab-pane name="meta">
          <template #label>元数据与数据样例</template>
        </el-tab-pane>
        <el-tab-pane name="dags">
          <template #label>作业 DAG</template>
        </el-tab-pane>
      </el-tabs>

      <!-- ============================== 脚本 ============================== -->
      <div v-if="activeTab === 'scripts'" class="scripts-panel">
        <div class="panel script-list">
          <div class="panel-title">
            <span>脚本列表</span>
            <el-button v-if="canEdit" type="primary" size="small" @click="openCreateScript">新建脚本</el-button>
          </div>
          <div v-loading="scriptsLoading" class="script-items">
            <div v-if="!scriptsLoading && scripts.length === 0" class="muted script-empty">暂无 HQL 脚本</div>
            <div
              v-for="script in scripts"
              :key="script.id"
              class="script-item"
              :class="{ active: script.id === selectedScriptId }"
              @click="selectScript(script)"
            >
              <div class="script-item-name">{{ script.name }}</div>
              <div class="script-item-meta">

                <span class="mono">v{{ script.currentVersion }}</span>
                <span v-if="script.defaultDb" class="mono">defaultDb: {{ script.defaultDb }}</span>
                <el-tag v-if="!script.enabled" size="small" type="info">已停用</el-tag>
              </div>
            </div>
          </div>
        </div>

        <div class="panel script-main">
          <template v-if="selectedScript">
            <div class="script-head">
              <div>
                <div class="script-title">{{ selectedScript.name }}</div>
                <div class="muted script-sub">
                  ID {{ selectedScript.id }} · 当前版本 v{{ selectedScript.currentVersion }} · 编辑区基于 v{{ editorVersionNo || '—' }} ·
                  默认库 {{ selectedScript.defaultDb || '未设置' }} · 超时 {{ selectedScript.timeoutSec }}s
                  <span v-if="!selectedScript.enabled" class="off-flag">已停用（不可用于执行）</span>
                  <span v-if="scriptDirty" class="dirty-flag">有未保存的修改</span>
                </div>
              </div>
              <div class="toolbar">
                <el-button v-if="canEdit" size="small" @click="openEditScript(selectedScript)">编辑脚本信息</el-button>
                <el-button v-if="canEdit" size="small" type="primary" :loading="savingVersion" :disabled="editorLoading || !scriptDirty" @click="saveNewVersion">
                  保存为新版本
                </el-button>
                <el-button v-if="canRun" size="small" type="success" plain :disabled="!selectedScript.enabled" @click="goExecute">
                  去执行
                </el-button>
              </div>
            </div>

            <div v-if="editorError" class="hint-box danger">{{ editorError }}</div>
            <div v-loading="editorLoading">
              <SqlEditor
                v-model="editorContent"
                :readonly="!canEdit"
                :rows="18"
                :min-height="400"
                placeholder="输入 HQL 脚本内容；保存为新版本后历史版本仍保留"
              />
            </div>
            <div class="version-area">
              <div class="version-grid">
                <div class="version-block">
                  <div class="block-title">版本内容查看</div>
                  <div class="toolbar">
                    <el-select :model-value="versionViewNo" size="small" style="width: 130px" :loading="versionLoading" @change="handleVersionViewChange">
                      <el-option v-for="no in versionOptions" :key="no" :label="`v${no}${no === selectedScript.currentVersion ? '（当前）' : ''}`" :value="no" />
                    </el-select>
                    <el-button
                      v-if="canEdit"
                      size="small"
                      type="warning"
                      plain
                      :loading="rollingBack"
                      :disabled="versionViewNo === selectedScript.currentVersion"
                      @click="rollbackTo(versionViewNo)"
                    >
                      回滚到 v{{ versionViewNo }}
                    </el-button>
                  </div>
                  <pre v-loading="versionLoading" class="code-block version-code">{{ versionContent || '（空）' }}</pre>
                </div>

                <div class="version-block">
                  <div class="block-title">版本 Diff 对比</div>
                  <div class="toolbar">
                    <span class="muted" style="font-size: 12px">从</span>
                    <el-select v-model="diffFrom" size="small" style="width: 90px">
                      <el-option v-for="no in versionOptions" :key="`from-${no}`" :label="`v${no}`" :value="no" />
                    </el-select>
                    <span class="muted" style="font-size: 12px">到</span>
                    <el-select v-model="diffTo" size="small" style="width: 90px">
                      <el-option v-for="no in versionOptions" :key="`to-${no}`" :label="`v${no}`" :value="no" />
                    </el-select>
                    <el-button size="small" type="primary" plain :loading="diffLoading" @click="loadDiff">查看 Diff</el-button>
                  </div>
                  <div v-if="diffError" class="hint-box danger" style="margin-top: 8px">{{ diffError }}</div>
                  <div v-if="diffResult" class="diff-wrap">
                    <div class="diff-summary">
                      v{{ diffResult.fromVersion }} → v{{ diffResult.toVersion }}：共 {{ diffResult.lines.length }} 行，变更
                      {{ diffResult.lines.filter((l) => l.changed).length }} 行
                    </div>
                    <div class="diff-table">
                      <div class="diff-head">
                        <span class="col-line">行</span>
                        <span class="col-side">v{{ diffResult.fromVersion }}</span>
                        <span class="col-side">v{{ diffResult.toVersion }}</span>
                      </div>
                      <div v-for="line in diffResult.lines" :key="line.line" class="diff-row" :class="{ changed: line.changed }">
                        <span class="col-line">{{ line.line }}</span>
                        <span class="col-side mono">{{ line.from === null ? '（无）' : line.from || ' ' }}</span>
                        <span class="col-side mono">{{ line.to === null ? '（无）' : line.to || ' ' }}</span>
                      </div>
                    </div>
                  </div>
                  <div v-else-if="!diffError" class="muted diff-empty">选择两个版本后点击「查看 Diff」，按行对比差异。</div>
                </div>
              </div>
            </div>
          </template>
          <el-empty v-else :description="canEdit ? '请选择左侧脚本，或新建一个 HQL 脚本' : '暂无脚本'" />
        </div>
      </div>

      <!-- ============================== 元数据与样例 ============================== -->
      <div v-if="activeTab === 'meta'" class="meta-panel">
        <div v-if="metaError" class="hint-box danger">
          {{ metaError }}
          <el-button link type="primary" @click="loadMetaAndSamples">重试</el-button>
        </div>

        <div class="panel">
          <div class="panel-title">
            <span>表元数据 <span class="sub">共 {{ tableMeta.length }} 条</span></span>
            <el-button size="small" :loading="metaLoading" @click="loadMetaAndSamples">刷新列表</el-button>
          </div>
          <el-table v-loading="metaLoading" :data="tableMeta" border size="small" :empty-text="'暂无表元数据记录'">
            <el-table-column type="expand">
              <template #default="scope">
                <div class="expand-box">
                  <div class="expand-title">DDL</div>
                  <pre class="code-block">{{ (scope.row as RepoTableMeta).ddl || '（无 DDL）' }}</pre>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="id" label="ID" width="64" />
            <el-table-column label="库.表" min-width="200">
              <template #default="scope">
                <span class="mono">{{ scope.row.dbName }}.{{ scope.row.tableName }}</span>
              </template>
            </el-table-column>
            <el-table-column label="连接" width="150">
              <template #default="scope">
                {{ scope.row.connectionId ? connectionName[scope.row.connectionId] ?? `#${scope.row.connectionId}` : '—' }}
              </template>
            </el-table-column>
            <el-table-column label="列" min-width="260">
              <template #default="scope">
                <span class="secondary">{{ parseColumns(scope.row) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="分区" min-width="140">
              <template #default="scope">{{ parsePartitions(scope.row) }}</template>
            </el-table-column>
            <el-table-column v-if="canEdit" label="操作" width="100" fixed="right">
              <template #default="scope">
                <el-button size="small" :loading="refreshingId === `meta-${scope.row.id}`" @click="refreshMeta(scope.row)">
                  刷新
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="panel">
          <div class="panel-title">
            <span>数据样例 <span class="sub">共 {{ samples.length }} 条</span></span>
          </div>
          <el-table v-loading="metaLoading" :data="samples" border size="small" :empty-text="'暂无数据样例记录'">
            <el-table-column type="expand">
              <template #default="scope">
                <div class="expand-box">
                  <div class="expand-title">样例数据（JSON，共 {{ scope.row.rowCount }} 行{{ scope.row.truncated ? '，已截断' : '' }}）</div>
                  <pre class="code-block sample-code">{{ prettyJson(scope.row.sample) }}</pre>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="id" label="ID" width="64" />
            <el-table-column label="库.表" min-width="200">
              <template #default="scope">
                <span class="mono">{{ scope.row.dbName }}.{{ scope.row.tableName }}</span>
              </template>
            </el-table-column>
            <el-table-column label="连接" width="150">
              <template #default="scope">
                {{ scope.row.connectionId ? connectionName[scope.row.connectionId] ?? `#${scope.row.connectionId}` : '—' }}
              </template>
            </el-table-column>
            <el-table-column label="行数 / 截断" width="130">
              <template #default="scope">
                {{ scope.row.rowCount }}
                <el-tag v-if="scope.row.truncated" size="small" type="warning" effect="plain">已截断</el-tag>
              </template>
            </el-table-column>
            <el-table-column v-if="canEdit" label="操作" width="100" fixed="right">
              <template #default="scope">
                <el-button size="small" :loading="refreshingId === `sample-${scope.row.id}`" @click="refreshSample(scope.row)">
                  刷新
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>

      <!-- ============================== 作业 DAG ============================== -->
      <DagDefinitionList
        v-if="activeTab === 'dags'"
        :team-id="teamId"
        :project-id="projectId"
        :repository-id="repositoryId"
        :can-edit="canEdit"
        :connections="connections"
      />
    </div>

    <el-dialog
      v-model="scriptDialogVisible"
      :title="scriptDialogMode === 'create' ? '新建 HQL 脚本' : `编辑脚本信息：${selectedScript?.name ?? ''}`"
      width="660px"
      :close-on-click-modal="false"
    >
      <div class="dialog-guide">
        默认库用于未限定库名的表；若脚本未使用 USE 且表名未限定库，提交执行时需要提供默认库，否则后端返回 400 UNQUALIFIED_TABLE。
        编辑已有脚本内容请在脚本编辑区修改后点击「保存为新版本」。
      </div>
      <form class="dialog-form" @submit.prevent="submitScriptForm">
        <div class="form-row">
          <label class="field">
            <span>脚本名称 <em>*</em></span>
            <el-input v-model="scriptForm.name" maxlength="128" placeholder="例如：sales_daily_insert" />
          </label>
          <label class="field">
            <span>默认库 defaultDb</span>
            <el-input v-model="scriptForm.defaultDb" placeholder="例如 teamcode_db（可为空）" class="mono" />
          </label>
        </div>
        <div class="form-row">
          <label class="field">
            <span>执行超时（秒）</span>
            <el-input-number v-model="scriptForm.timeoutSec" :min="1" :max="86400" style="width: 100%" />
          </label>
          <label class="field">
            <span>启用状态</span>
            <el-switch v-model="scriptForm.enabled" active-text="启用" inactive-text="停用" />
          </label>
        </div>
        <label class="field">
          <span>描述</span>
          <el-input v-model="scriptForm.description" type="textarea" :rows="2" placeholder="可选" />
        </label>
        <label v-if="scriptDialogMode === 'create'" class="field">
          <span>脚本初始内容（保存为 v1）<em>*</em></span>
          <SqlEditor v-model="scriptForm.content" :rows="10" :min-height="220" :show-meta="false" placeholder="输入 HQL 内容" />
        </label>
        <div v-if="scriptFormError" class="hint-box danger">{{ scriptFormError }}</div>
      </form>
      <template #footer>
        <el-button @click="scriptDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="scriptSaving" @click="submitScriptForm">
          {{ scriptDialogMode === 'create' ? '创建脚本' : '保存修改' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.scripts-panel {
  display: grid;
  grid-template-columns: 240px 1fr;
  gap: 14px;
  align-items: start;
}

.script-list {
  padding: 12px;
}

.script-items {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-height: 80px;
  max-height: 640px;
  overflow: auto;
}

.script-empty {
  padding: 18px 0;
  text-align: center;
  font-size: 13px;
}

.script-item {
  border: 1px solid var(--dwm-border);
  border-radius: 5px;
  padding: 8px 10px;
  cursor: pointer;
  transition: all 0.15s ease;
}

.script-item:hover {
  border-color: var(--dwm-border-strong);
  background: var(--dwm-panel-alt);
}

.script-item.active {
  border-color: var(--dwm-primary);
  background: var(--dwm-primary-soft);
  box-shadow: inset 3px 0 0 var(--dwm-primary);
}

.script-item-name {
  font-weight: 600;
  font-size: 13px;
  word-break: break-word;
}

.script-item-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 3px;
  font-size: 11.5px;
  color: var(--dwm-text-secondary);
}

.script-main {
  min-width: 0;
}

.script-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}

.script-title {
  font-family: var(--dwm-font-display);
  font-size: 18px;
  font-weight: 700;
}

.script-sub {
  font-family: var(--dwm-font-mono);
  font-size: 11.5px;
  margin-top: 3px;
}

.dirty-flag {
  margin-left: 8px;
  color: #8a5600;
  background: #fbf1d8;
  border: 1px solid #e7cd8d;
  border-radius: 3px;
  padding: 0 7px;
  font-family: var(--dwm-font-body);
  font-weight: 600;
}

.off-flag {
  margin-left: 8px;
  color: #5a564d;
  background: #efebe1;
  border: 1px solid #d5cdbc;
  border-radius: 3px;
  padding: 0 7px;
  font-family: var(--dwm-font-body);
  font-weight: 600;
}

.version-area {
  margin-top: 14px;
  border-top: 1px dashed var(--dwm-border-strong);
  padding-top: 12px;
}

.version-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
}

.version-block {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.block-title {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12.5px;
  font-weight: 700;
  letter-spacing: 0.02em;
  color: var(--dwm-text);
}

.block-title::before {
  content: '';
  width: 4px;
  height: 11px;
  background: var(--dwm-primary);
}

.version-code {
  max-height: 260px;
  min-height: 120px;
}

.diff-wrap {
  border: 1px solid var(--dwm-border);
  border-radius: 5px;
  overflow: hidden;
}

.diff-summary {
  padding: 6px 10px;
  background: #f4eee1;
  font-size: 12px;
  color: var(--dwm-text-secondary);
  border-bottom: 1px solid var(--dwm-border);
}

.diff-table {
  max-height: 230px;
  overflow: auto;
  font-family: var(--dwm-font-mono);
  font-size: 12px;
}

.diff-head,
.diff-row {
  display: grid;
  grid-template-columns: 44px 1fr 1fr;
}

.diff-head {
  position: sticky;
  top: 0;
  background: #f4eee1;
  color: #4c473d;
  font-weight: 700;
  z-index: 1;
}

.diff-row {
  border-top: 1px solid #efe8d8;
  background: transparent;
}

.diff-row.changed {
  background: #fbf1d8;
}

.diff-row.changed .col-line {
  color: #a63c12;
  font-weight: 700;
}

.col-line {
  padding: 3px 6px;
  text-align: right;
  color: var(--dwm-text-muted);
  border-right: 1px solid #e9e1d0;
}

.col-side {
  padding: 3px 8px;
  white-space: pre-wrap;
  word-break: break-all;
  border-right: 1px solid #e9e1d0;
}

.col-side:last-child {
  border-right: none;
}

.diff-empty {
  padding: 18px;
  text-align: center;
  border: 1px dashed var(--dwm-border-strong);
  border-radius: 5px;
  font-size: 12.5px;
}

.meta-panel {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.expand-box {
  padding: 8px 14px 12px;
}

.expand-title {
  font-size: 12px;
  color: var(--dwm-text-secondary);
  margin-bottom: 6px;
}

.sample-code {
  max-height: 260px;
}

.dialog-form {
  display: flex;
  flex-direction: column;
  gap: 13px;
}

.form-row {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 12px;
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
</style>
