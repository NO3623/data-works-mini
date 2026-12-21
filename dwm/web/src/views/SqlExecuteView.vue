<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { ConnectionView, HqlScript, Project, Repository } from '@/types/api'
import * as projectApi from '@/api/projects'
import * as repoApi from '@/api/repositories'
import * as connectionApi from '@/api/connections'
import * as executionApi from '@/api/execution'
import SqlEditor from '@/components/SqlEditor.vue'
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
const canRun = computed(() => teamStore.can('DEVELOPER'))

const loading = ref(false)
const loadError = ref('')
const repos = ref<RepoOption[]>([])
const connections = ref<ConnectionView[]>([])
const scripts = ref<HqlScript[]>([])
const scriptsLoading = ref(false)

const selectedRepositoryId = ref<number | null>(null)
const selectedConnectionId = ref<number | null>(null)
const defaultDb = ref('')
const sqlText = ref('')
const selectedScriptId = ref<number | null>(null)
const loadedScriptInfo = ref('')
const scriptLoading = ref(false)

const submitting = ref(false)
const submitError = ref('')
const dangerConfirmed = ref(false)

const selectedRepo = computed(() => repos.value.find((repo) => repo.id === selectedRepositoryId.value) ?? null)

const guideLead = computed(
  () =>
    `在当前团队 ${teamStore.currentTeamName} 的代码库上编辑并提交 HQL。提交后进入共享执行队列，可跳转执行详情查看排队原因、耗时与结果。`,
)

const guidePoints = [
  {
    term: '连接与默认库',
    desc: '执行连接默认代入代码库的默认连接，连接必须属于当前团队且处于启用状态；默认库在脚本内无 USE 且表名未限定库时使用，未提供且无法确定库名将返回 400 UNQUALIFIED_TABLE。',
  },
  {
    term: '从脚本载入',
    desc: '载入的是脚本当前版本内容；编辑后提交按当前编辑器内容执行，不会自动保存回脚本。',
  },
  {
    term: '提交与结果',
    desc: '提交后自动跳转到执行详情页；执行失败/超时原因会显示在详情中；INSERT INTO 属追加写入，重复执行可能产生重复数据，建议改为 INSERT OVERWRITE 按分区覆盖或先确认幂等。',
  },
  {
    term: '危险 DDL',
    desc: 'DROP DATABASE ... CASCADE 仅平台 ADMIN 可执行，且需要勾选确认（服务端 confirm=true）。',
  },
]

const hasInsertInto = computed(() => /\binsert\s+into\b/i.test(sqlText.value))
const hasDangerDdl = computed(() => /\bdrop\s+database\b[\s\S]*\bcascade\b/i.test(sqlText.value) || /\bdrop\s+database\b/i.test(sqlText.value) && /\bcascade\b/i.test(sqlText.value))
const hasWriteHint = computed(() => /\b(insert|update|delete|merge|create|drop|alter|truncate|load)\b/i.test(sqlText.value))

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
      connectionApi.listConnections(teamId.value),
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
    }
    await handleRepositoryChange(true)
    const queryScriptId = Number(route.query.scriptId)
    if (Number.isInteger(queryScriptId) && queryScriptId > 0) {
      const script = scripts.value.find((item) => item.id === queryScriptId)
      if (script) await loadScript(script)
    }
  } catch (error) {
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

async function handleRepositoryChange(initial = false): Promise<void> {
  submitError.value = ''
  selectedScriptId.value = null
  loadedScriptInfo.value = ''
  if (!initial) {
    sqlText.value = ''
    defaultDb.value = ''
  }
  const repo = selectedRepo.value
  if (!repo) {
    selectedConnectionId.value = null
    scripts.value = []
    return
  }
  if (repo.defaultConnectionId && connections.value.some((c) => c.id === repo.defaultConnectionId)) {
    selectedConnectionId.value = repo.defaultConnectionId
  } else if (selectedConnectionId.value === null) {
    const enabled = connections.value.find((c) => c.enabled)
    selectedConnectionId.value = enabled ? enabled.id : connections.value[0]?.id ?? null
  }
  scriptsLoading.value = true
  try {
    scripts.value = await repoApi.listScripts(teamId.value, repo.projectId, repo.id)
  } catch (error) {
    scripts.value = []
    ElMessage.warning(`加载代码库脚本失败：${describeError(error)}`)
  } finally {
    scriptsLoading.value = false
  }
}

async function handleScriptSelect(scriptId: number | null): Promise<void> {
  if (scriptId === null) {
    selectedScriptId.value = null
    loadedScriptInfo.value = ''
    return
  }
  const script = scripts.value.find((item) => item.id === scriptId)
  if (script) await loadScript(script)
}

async function loadScript(script: HqlScript): Promise<void> {
  const repo = selectedRepo.value
  if (!repo) return
  selectedScriptId.value = script.id
  scriptLoading.value = true
  submitError.value = ''
  try {
    const version = await repoApi.getScriptVersion(teamId.value, repo.projectId, repo.id, script.id, script.currentVersion)
    sqlText.value = version.content ?? ''
    defaultDb.value = script.defaultDb ?? ''
    loadedScriptInfo.value = `已载入脚本「${script.name}」当前版本 v${script.currentVersion}（编辑后提交将按当前编辑器内容执行，不自动保存回脚本）`
    if (!selectedConnectionId.value && repo.defaultConnectionId) selectedConnectionId.value = repo.defaultConnectionId
  } catch (error) {
    submitError.value = `载入脚本内容失败：${describeError(error)}`
  } finally {
    scriptLoading.value = false
  }
}

function clearEditor(): void {
  sqlText.value = ''
  selectedScriptId.value = null
  loadedScriptInfo.value = ''
  submitError.value = ''
  dangerConfirmed.value = false
}

async function submit(): Promise<void> {
  submitError.value = ''
  if (!canRun.value) {
    submitError.value = '当前团队角色不足：提交执行需要 DEVELOPER 或 OWNER 角色。'
    return
  }
  const repo = selectedRepo.value
  if (!repo) {
    submitError.value = '请选择代码库'
    return
  }
  if (!selectedConnectionId.value) {
    submitError.value = '请选择执行连接'
    return
  }
  if (!sqlText.value.trim()) {
    submitError.value = '请输入要执行的 HQL 内容'
    return
  }
  if (hasDangerDdl.value && !dangerConfirmed.value) {
    submitError.value = '检测到 DROP DATABASE ... CASCADE 危险 DDL：请勾选确认后再提交（仅平台 ADMIN 可执行）。'
    return
  }
  submitting.value = true
  try {
    const task = await executionApi.submitExecution(teamId.value, repo.id, {
      sqlText: sqlText.value,
      defaultDb: defaultDb.value.trim() || undefined,
      connectionId: selectedConnectionId.value,
      confirm: dangerConfirmed.value ? true : undefined,
    })
    ElMessage.success(`已提交执行任务 #${task.id}（${task.taskType === 'WRITE' ? 'WRITE 写入' : 'READ 只读'}）`)
    await router.push(`/executions/${task.id}`)
  } catch (error) {
    submitError.value = describeError(error)
  } finally {
    submitting.value = false
  }
}

watch(selectedRepositoryId, (next, prev) => {
  if (next === prev) return
  if (loading.value) return
  void handleRepositoryChange(false)
})
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="page-eyebrow">03 / 研发资产 · HQL RUNNER</div>
        <h1 class="page-title">HQL 执行</h1>
      </div>
      <div class="page-actions">
        <el-button @click="router.push('/executions')">执行历史</el-button>
        <el-button @click="router.push('/sql')">重置表单</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints">
      <div class="hint-box info">
        提交执行至少需要 DEVELOPER 角色；READ = SELECT / SHOW / DESCRIBE / EXPLAIN / SET / USE，其余语句（含 DDL）归为 WRITE。
        WRITE 任务受全局写锁保护，等锁超时 300 秒；取消或超时后提示「写入可能不完整，请校验目标表」。
      </div>
    </PageGuide>

    <div v-if="!canRun" class="hint-box warn">
      当前角色为 {{ teamStore.isAdmin ? '平台 ADMIN' : teamStore.currentRole }}：提交执行需要 DEVELOPER 及以上角色；你仍可编辑查看，但提交会被服务端拒绝。
    </div>

    <div v-if="loadError" class="hint-box danger">
      {{ loadError }}
      <el-button link type="primary" @click="initialize">重试</el-button>
    </div>

    <div v-if="!loading && repos.length === 0 && !loadError" class="hint-box info">
      当前团队还没有可用的代码库。请先到「项目」页创建项目并在项目下创建代码库。
      <el-button link type="primary" @click="router.push('/projects')">前往项目</el-button>
    </div>

    <div v-loading="loading" class="exec-grid">
      <div class="panel">
        <div class="panel-title">执行上下文</div>
        <div class="form">
          <label class="field">
            <span>代码库 <em>*</em></span>
            <el-select v-model="selectedRepositoryId" placeholder="选择代码库" filterable style="width: 100%">
              <el-option
                v-for="repo in repos"
                :key="repo.id"
                :label="`${repo.projectName} / ${repo.name}`"
                :value="repo.id"
              />
            </el-select>
          </label>

          <label class="field">
            <span>执行连接 <em>*</em></span>
            <el-select v-model="selectedConnectionId" placeholder="选择 Hive 连接" style="width: 100%">
              <el-option
                v-for="conn in connections"
                :key="conn.id"
                :label="`${conn.name}（${conn.clusterRef}）${conn.enabled ? '' : ' · 已停用'}`"
                :value="conn.id"
              />
            </el-select>
          </label>

          <label class="field">
            <span>默认库 defaultDb</span>
            <el-input v-model="defaultDb" placeholder="例如 teamcode_db（可为空）" class="mono" />
          </label>

          <label class="field">
            <span>从脚本载入（可选）</span>
            <el-select
              :model-value="selectedScriptId"
              :loading="scriptsLoading"
              clearable
              placeholder="选择代码库内脚本，载入当前版本内容"
              style="width: 100%"
              @change="handleScriptSelect"
            >
              <el-option
                v-for="script in scripts"
                :key="script.id"
                :label="`${script.name}（v${script.currentVersion}${script.enabled ? '' : ' · 已停用'}）`"
                :value="script.id"
                :disabled="!script.enabled"
              />
            </el-select>
            <span v-if="loadedScriptInfo" class="field-tip script-info">{{ loadedScriptInfo }}</span>
          </label>
        </div>
      </div>

      <div class="panel">
        <div class="panel-title">
          <span>HQL 编辑器 <span class="sub">{{ selectedRepo ? `${selectedRepo.projectName} / ${selectedRepo.name}` : '未选择代码库' }}</span></span>
          <div class="toolbar">
            <el-button size="small" :disabled="!sqlText" @click="clearEditor">清空</el-button>
          </div>
        </div>

        <div v-loading="scriptLoading">
          <SqlEditor v-model="sqlText" :rows="22" :min-height="460" placeholder="输入 HQL，例如：&#10;SELECT * FROM teamcode_db.sales_daily LIMIT 100;&#10;-- 或写入：INSERT INTO teamcode_db.sales_daily SELECT ..." />
        </div>

        <div v-if="hasInsertInto" class="hint-box warn" style="margin-top: 10px">
          幂等提示：检测到 <code>INSERT INTO</code>。追加写入重复执行会产生重复数据，请确认幂等性（例如改为
          <code>INSERT OVERWRITE</code> 按分区覆盖，或在执行前确认目标表数据）。
        </div>
        <div v-else-if="hasWriteHint" class="hint-box info" style="margin-top: 10px">
          检测到写类语句：将按 WRITE 任务排队（受全局写并发与写锁约束）。取消或超时后请校验目标表数据是否完整。
        </div>

        <div v-if="hasDangerDdl" class="hint-box danger" style="margin-top: 10px">
          <div>检测到 <code>DROP DATABASE ... CASCADE</code> 危险 DDL：仅平台 ADMIN 可执行，且需要服务端 confirm=true。</div>
          <el-checkbox v-model="dangerConfirmed" style="margin-top: 6px">我已知悉风险并确认执行（confirm=true）</el-checkbox>
        </div>

        <div v-if="submitError" class="hint-box danger" style="margin-top: 10px">{{ submitError }}</div>

        <div class="submit-bar">
          <div class="muted submit-tip">{{ sqlText.split('\n').length }} 行</div>
          <el-button type="primary" size="large" :loading="submitting" :disabled="!canRun || !selectedRepo" @click="submit">
            提交执行
          </el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.exec-grid {
  display: grid;
  grid-template-columns: 340px 1fr;
  gap: 14px;
  align-items: start;
}

.form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.field em {
  color: #b42318;
  font-style: normal;
}

.script-info {
  color: var(--dwm-text-secondary);
}

.hint-box code {
  background: rgba(23, 24, 28, 0.08);
  padding: 1px 5px;
  border-radius: 3px;
  font-family: var(--dwm-font-mono);
  font-size: 12px;
}

.submit-bar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  margin-top: 12px;
}

.submit-tip {
  font-family: var(--dwm-font-mono);
  font-size: 11.5px;
}
</style>
