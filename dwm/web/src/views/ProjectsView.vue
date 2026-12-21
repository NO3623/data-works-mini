<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { Project } from '@/types/api'
import * as projectApi from '@/api/projects'
import { useTeamStore } from '@/stores/team'
import { describeError } from '@/utils/http'
import PageGuide from '@/components/PageGuide.vue'

const router = useRouter()
const teamStore = useTeamStore()

const items = ref<Project[]>([])
const loading = ref(false)
const loadError = ref('')
const deletingId = ref<number | null>(null)

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const editingId = ref<number | null>(null)
const saving = ref(false)
const formError = ref('')
const form = reactive({ code: '', name: '', description: '' })

const canEdit = computed(() => teamStore.can('DEVELOPER'))
const canView = computed(() => teamStore.can('VIEWER'))
const teamId = computed(() => teamStore.currentTeamId)

const guideLead = computed(
  () => `当前团队：${teamStore.currentTeamName}。项目下管理需求、设计文档与代码库（脚本、元数据、样例、作业 DAG）。`,
)

const guidePoints = [
  {
    term: '项目 code',
    desc: '2–31 位小写字母/数字/下划线，需以小写字母开头，创建后不可修改。',
  },
  {
    term: '权限',
    desc: '新建/编辑/删除项目需要 DEVELOPER 及以上角色；VIEWER 仅可查看。',
  },
  {
    term: '删除影响',
    desc: '删除项目会级联删除其下的需求、设计文档、代码库（含 HQL 脚本、表元数据、样例、作业 DAG 与运行记录），且不可恢复。',
  },
]

onMounted(async () => {
  await reload()
})

async function reload(): Promise<void> {
  if (teamId.value === null) return
  loading.value = true
  loadError.value = ''
  try {
    items.value = await projectApi.listProjects(teamId.value)
  } catch (error) {
    loadError.value = describeError(error)
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  dialogMode.value = 'create'
  editingId.value = null
  form.code = ''
  form.name = ''
  form.description = ''
  formError.value = ''
  dialogVisible.value = true
}

function openEdit(project: Project): void {
  dialogMode.value = 'edit'
  editingId.value = project.id
  form.code = project.code
  form.name = project.name
  form.description = project.description ?? ''
  formError.value = ''
  dialogVisible.value = true
}

async function submit(): Promise<void> {
  if (teamId.value === null) return
  formError.value = ''
  const name = form.name.trim()
  if (!name) {
    formError.value = '请填写项目名称'
    return
  }
  if (dialogMode.value === 'create') {
    const code = form.code.trim()
    if (!/^[a-z][a-z0-9_]{1,30}$/.test(code)) {
      formError.value = '项目 code 需以小写字母开头，仅含小写字母、数字、下划线，长度 2–31'
      return
    }
    saving.value = true
    try {
      const created = await projectApi.createProject(teamId.value, {
        code,
        name,
        description: form.description.trim() || undefined,
      })
      dialogVisible.value = false
      ElMessage.success('项目已创建')
      await reload()
      await router.push(`/projects/${created.id}`)
    } catch (error) {
      formError.value = describeError(error)
    } finally {
      saving.value = false
    }
    return
  }
  if (editingId.value !== null) {
    saving.value = true
    try {
      await projectApi.updateProject(teamId.value, editingId.value, {
        name,
        description: form.description.trim(),
      })
      dialogVisible.value = false
      ElMessage.success('项目已更新')
      await reload()
    } catch (error) {
      formError.value = describeError(error)
    } finally {
      saving.value = false
    }
  }
}

async function remove(project: Project): Promise<void> {
  if (teamId.value === null) return
  try {
    await ElMessageBox.confirm(
      `确认删除项目「${project.name}」？删除项目会级联删除其下的需求、设计文档、代码库（含 HQL 脚本、表元数据、样例、作业 DAG 与运行记录），且不可恢复。`,
      '删除项目',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'error', confirmButtonClass: 'el-button--danger' },
    )
  } catch {
    return
  }
  deletingId.value = project.id
  try {
    await projectApi.deleteProject(teamId.value, project.id)
    ElMessage.success('项目已删除')
    await reload()
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    deletingId.value = null
  }
}

function openDetail(project: Project): void {
  void router.push(`/projects/${project.id}`)
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="page-eyebrow">03 / 研发资产 · PROJECTS</div>
        <h1 class="page-title">项目</h1>
      </div>
      <div class="page-actions">
        <el-button :loading="loading" @click="reload">刷新</el-button>
        <el-button v-if="canEdit" type="primary" @click="openCreate">新建项目</el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="!canEdit" class="hint-box info">当前角色仅可查看项目；新建/编辑/删除项目需要 DEVELOPER 及以上角色。</div>

    <div v-if="loadError" class="hint-box danger">
      {{ loadError }}
      <el-button link type="primary" @click="reload">重试</el-button>
    </div>

    <div class="panel">
      <div class="panel-title">
        <span>项目列表 <span class="sub">共 {{ items.length }} 个</span></span>
      </div>
      <el-table
        v-loading="loading"
        :data="items"
        border
        size="small"
        :empty-text="canView ? '暂无项目，点击右上角「新建项目」开始' : '无权查看'"
      >
        <el-table-column prop="id" label="ID" width="70" />
        <el-table-column label="项目" min-width="220">
          <template #default="scope">
            <el-link type="primary" :underline="false" style="font-weight: 600" @click="openDetail(scope.row)">
              {{ scope.row.name }}
            </el-link>
            <div class="muted mono" style="font-size: 12px">{{ scope.row.code }}</div>
          </template>
        </el-table-column>
        <el-table-column label="描述" min-width="260">
          <template #default="scope">
            <span class="secondary">{{ scope.row.description || '—' }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="ownerId" label="负责人 ID" width="100">
          <template #default="scope">{{ scope.row.ownerId ?? '—' }}</template>
        </el-table-column>
        <el-table-column label="操作" width="230" fixed="right">
          <template #default="scope">
            <div class="table-actions">
              <el-button size="small" type="primary" plain @click="openDetail(scope.row)">进入项目</el-button>
              <el-button v-if="canEdit" size="small" @click="openEdit(scope.row)">编辑</el-button>
              <el-button
                v-if="canEdit"
                size="small"
                type="danger"
                plain
                :loading="deletingId === scope.row.id"
                @click="remove(scope.row)"
              >
                删除
              </el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogMode === 'create' ? '新建项目' : '编辑项目'"
      width="500px"
      :close-on-click-modal="false"
    >
      <div class="dialog-guide">
        项目 code 为 2–31 位小写字母/数字/下划线（小写字母开头），用于接口与资产标识，创建后不可修改。
      </div>
      <form class="dialog-form" @submit.prevent="submit">
        <label class="field">
          <span>项目 code <em>*</em></span>
          <el-input
            v-model="form.code"
            :disabled="dialogMode === 'edit'"
            placeholder="小写字母开头，如 sales_report"
            maxlength="31"
          />
        </label>
        <label class="field">
          <span>项目名称 <em>*</em></span>
          <el-input v-model="form.name" maxlength="128" placeholder="例如：销售报表" />
        </label>
        <label class="field">
          <span>描述</span>
          <el-input v-model="form.description" type="textarea" :rows="3" placeholder="可选" />
        </label>
        <div v-if="formError" class="hint-box danger">{{ formError }}</div>
      </form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">
          {{ dialogMode === 'create' ? '创建' : '保存' }}
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.dialog-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.field em {
  color: #b42318;
  font-style: normal;
}
</style>
