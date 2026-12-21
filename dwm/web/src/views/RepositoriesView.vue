<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { ConnectionView, Project, Repository } from '@/types/api'
import * as projectApi from '@/api/projects'
import * as repoApi from '@/api/repositories'
import * as connectionApi from '@/api/connections'
import { useTeamStore } from '@/stores/team'
import { describeError } from '@/utils/http'
import PageGuide from '@/components/PageGuide.vue'

interface RepoRow extends Repository {
  projectName: string
  projectCode: string
}

const router = useRouter()
const teamStore = useTeamStore()
const teamId = computed(() => teamStore.currentTeamId ?? 0)
const canEdit = computed(() => teamStore.can('DEVELOPER'))

const rows = ref<RepoRow[]>([])
const projects = ref<Project[]>([])
const connections = ref<ConnectionView[]>([])
const loading = ref(false)
const loadError = ref('')
const filterProject = ref<number | 'all'>('all')

const dialogVisible = ref(false)
const creating = ref(false)
const createError = ref('')
const form = reactive({ projectId: '' as string, name: '', description: '', defaultConnectionId: '' as string })

const filteredRows = computed(() =>
  filterProject.value === 'all' ? rows.value : rows.value.filter((row) => row.projectId === filterProject.value),
)

const connectionName = computed(() => {
  const map: Record<number, string> = {}
  for (const item of connections.value) map[item.id] = item.name
  return map
})

const guideLead = computed(
  () =>
    `当前团队：${teamStore.currentTeamName} 下的全部代码库。代码库内管理 HQL 脚本（版本/Diff/回滚）、表元数据与数据样例、作业 DAG 定义。`,
)

const guidePoints = [
  {
    term: '归属关系',
    desc: '代码库必须归属于某个项目；默认连接用于执行或采样时默认代入，未设置时可手动选择团队内的启用连接。',
  },
  {
    term: '创建权限',
    desc: '新建代码库需要 DEVELOPER 及以上角色；若当前团队还没有项目，请先到「项目」页创建项目。',
  },
]

onMounted(async () => {
  await reload()
})

async function reload(): Promise<void> {
  if (!teamId.value) return
  loading.value = true
  loadError.value = ''
  try {
    const [projectList, connList] = await Promise.all([
      projectApi.listProjects(teamId.value),
      connectionApi.listConnections(teamId.value).catch(() => [] as ConnectionView[]),
    ])
    projects.value = projectList
    connections.value = connList
    const repoLists = await Promise.all(
      projectList.map((project) =>
        repoApi
          .listRepositories(teamId.value, project.id)
          .then((list) => list.map((repo) => ({ ...repo, projectName: project.name, projectCode: project.code })))
          .catch(() => [] as RepoRow[]),
      ),
    )
    rows.value = repoLists.flat()
  } catch (error) {
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  form.projectId = projects.value.length > 0 ? String(projects.value[0].id) : ''
  form.name = ''
  form.description = ''
  form.defaultConnectionId = ''
  createError.value = ''
  dialogVisible.value = true
}

async function submitCreate(): Promise<void> {
  createError.value = ''
  const projectId = Number(form.projectId)
  if (!Number.isInteger(projectId) || projectId <= 0) {
    createError.value = '请选择所属项目（若当前团队还没有项目，请先创建项目）'
    return
  }
  const name = form.name.trim()
  if (!name) {
    createError.value = '请填写代码库名称'
    return
  }
  creating.value = true
  try {
    const created = await repoApi.createRepository(teamId.value, projectId, {
      name,
      description: form.description.trim() || undefined,
      defaultConnectionId: form.defaultConnectionId === '' ? null : Number(form.defaultConnectionId),
    })
    dialogVisible.value = false
    ElMessage.success('代码库已创建')
    await router.push(`/repositories/${created.id}`)
  } catch (error) {
    createError.value = describeError(error)
  } finally {
    creating.value = false
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="page-eyebrow">03 / 研发资产 · REPOSITORIES</div>
        <h1 class="page-title">代码库</h1>
      </div>
      <div class="page-actions">
        <el-button :loading="loading" @click="reload">刷新</el-button>
        <el-button v-if="canEdit" type="primary" @click="openCreate">新建代码库</el-button>
        <el-button @click="router.push('/projects')">前往项目</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="loadError" class="hint-box danger">
      {{ loadError }}
      <el-button link type="primary" @click="reload">重试</el-button>
    </div>

    <div class="panel">
      <div class="panel-title">
        <span>全部代码库 <span class="sub">共 {{ rows.length }} 个</span></span>
        <div class="toolbar">
          <span class="muted" style="font-size: 12px">按项目筛选</span>
          <el-select v-model="filterProject" style="width: 200px" size="small">
            <el-option label="全部项目" value="all" />
            <el-option v-for="proj in projects" :key="proj.id" :label="`${proj.name}（${proj.code}）`" :value="proj.id" />
          </el-select>
        </div>
      </div>

      <el-table
        v-loading="loading"
        :data="filteredRows"
        border
        size="small"
        :empty-text="projects.length === 0 ? '当前团队还没有项目，请先到「项目」页创建项目' : '暂无代码库'"
      >
        <el-table-column prop="id" label="ID" width="64" />
        <el-table-column label="代码库" min-width="220">
          <template #default="scope">
            <el-link type="primary" :underline="false" style="font-weight: 600" @click="router.push(`/repositories/${scope.row.id}`)">
              {{ scope.row.name }}
            </el-link>
            <div class="muted pre-wrap" style="font-size: 12px">{{ scope.row.description || '暂无描述' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="所属项目" min-width="180">
          <template #default="scope">
            <el-link :underline="false" @click="router.push(`/projects/${scope.row.projectId}`)">
              {{ scope.row.projectName }}
            </el-link>
            <span class="muted mono" style="font-size: 12px; margin-left: 6px">{{ scope.row.projectCode }}</span>
          </template>
        </el-table-column>
        <el-table-column label="默认连接" width="180">
          <template #default="scope">
            <span v-if="scope.row.defaultConnectionId">
              {{ connectionName[scope.row.defaultConnectionId] ?? `连接 #${scope.row.defaultConnectionId}` }}
            </span>
            <span v-else class="muted">未设置</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="scope">
            <div class="table-actions">
              <el-button size="small" type="primary" plain @click="router.push(`/repositories/${scope.row.id}`)">
                打开
              </el-button>
              <el-button size="small" @click="router.push(`/projects/${scope.row.projectId}`)">所属项目</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="dialogVisible" title="新建代码库" width="520px" :close-on-click-modal="false">
      <div v-if="projects.length === 0" class="dialog-guide">
        当前团队还没有项目，请先到「项目」页创建项目。
      </div>
      <form class="dialog-form" @submit.prevent="submitCreate">
        <label class="field">
          <span>所属项目 <em>*</em></span>
          <el-select v-model="form.projectId" placeholder="选择项目" style="width: 100%" :disabled="projects.length === 0">
            <el-option v-for="proj in projects" :key="proj.id" :label="`${proj.name}（${proj.code}）`" :value="String(proj.id)" />
          </el-select>
        </label>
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
          <el-select v-model="form.defaultConnectionId" clearable placeholder="不设置" style="width: 100%">
            <el-option v-for="conn in connections" :key="conn.id" :label="conn.name" :value="String(conn.id)" />
          </el-select>
        </label>
        <div v-if="createError" class="hint-box danger">{{ createError }}</div>
      </form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建并打开</el-button>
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

.field em {
  color: #b42318;
  font-style: normal;
}
</style>
