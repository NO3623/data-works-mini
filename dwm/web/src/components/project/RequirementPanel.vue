<script setup lang="ts">
import { reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { Requirement } from '@/types/api'
import * as projectApi from '@/api/projects'
import { describeError } from '@/utils/http'

const props = defineProps<{
  teamId: number
  projectId: number
  canEdit: boolean
  requirements: Requirement[]
  loading: boolean
}>()

const emit = defineEmits<{
  (e: 'refresh'): void
}>()

const STATUS_OPTIONS = [
  { value: 'OPEN', label: 'OPEN 待处理' },
  { value: 'IN_PROGRESS', label: 'IN_PROGRESS 进行中' },
  { value: 'DONE', label: 'DONE 已完成' },
  { value: 'CANCELLED', label: 'CANCELLED 已取消' },
]

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const editingId = ref<number | null>(null)
const saving = ref(false)
const formError = ref('')
const deletingId = ref<number | null>(null)
const form = reactive({
  code: '',
  title: '',
  description: '',
  status: 'OPEN',
  ownerId: '' as string,
})

function statusLabel(value: string): string {
  const found = STATUS_OPTIONS.find((item) => item.value === value)
  return found ? found.label : value || '—'
}

function openCreate(): void {
  dialogMode.value = 'create'
  editingId.value = null
  form.code = ''
  form.title = ''
  form.description = ''
  form.status = 'OPEN'
  form.ownerId = ''
  formError.value = ''
  dialogVisible.value = true
}

function openEdit(item: Requirement): void {
  dialogMode.value = 'edit'
  editingId.value = item.id
  form.code = item.code
  form.title = item.title
  form.description = item.description ?? ''
  form.status = item.status || 'OPEN'
  form.ownerId = item.ownerId !== null && item.ownerId !== undefined ? String(item.ownerId) : ''
  formError.value = ''
  dialogVisible.value = true
}

async function submit(): Promise<void> {
  formError.value = ''
  const title = form.title.trim()
  if (!title) {
    formError.value = '请填写需求标题'
    return
  }
  saving.value = true
  try {
    if (dialogMode.value === 'create') {
      const code = form.code.trim()
      if (!code) {
        formError.value = '请填写需求编号 code'
        saving.value = false
        return
      }
      let ownerId: number | null = null
      if (form.ownerId.trim()) {
        const parsed = Number(form.ownerId)
        if (!Number.isInteger(parsed) || parsed <= 0) {
          formError.value = '负责人 ID 需为正整数'
          saving.value = false
          return
        }
        ownerId = parsed
      }
      await projectApi.createRequirement(props.teamId, props.projectId, {
        code,
        title,
        description: form.description.trim() || undefined,
        status: form.status || undefined,
        ownerId,
      })
      ElMessage.success('需求已创建')
    } else if (editingId.value !== null) {
      await projectApi.updateRequirement(props.teamId, props.projectId, editingId.value, {
        title,
        description: form.description.trim(),
        status: form.status,
      })
      ElMessage.success('需求已更新')
    }
    dialogVisible.value = false
    emit('refresh')
  } catch (error) {
    formError.value = describeError(error)
  } finally {
    saving.value = false
  }
}

async function remove(item: Requirement): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认删除需求「${item.code} · ${item.title}」？`, '删除需求', {
      confirmButtonText: '确认删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  deletingId.value = item.id
  try {
    await projectApi.deleteRequirement(props.teamId, props.projectId, item.id)
    ElMessage.success('需求已删除')
    emit('refresh')
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    deletingId.value = null
  }
}
</script>

<template>
  <div class="panel">
    <div class="panel-title">
      <span>需求列表 <span class="sub">共 {{ requirements.length }} 条</span></span>
      <el-button v-if="canEdit" type="primary" size="small" @click="openCreate">新建需求</el-button>
    </div>

    <el-table
      v-loading="loading"
      :data="requirements"
      border
      size="small"
      :empty-text="canEdit ? '暂无需求，点击「新建需求」开始' : '暂无需求'"
    >
      <el-table-column prop="id" label="ID" width="64" />
      <el-table-column prop="code" label="编号" width="130" />
      <el-table-column prop="title" label="标题" min-width="180" />
      <el-table-column label="描述" min-width="240">
        <template #default="scope">
          <span class="secondary pre-wrap">{{ scope.row.description || '—' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="140">
        <template #default="scope">
          <el-tag size="small" :type="scope.row.status === 'DONE' ? 'success' : scope.row.status === 'CANCELLED' ? 'info' : 'warning'" effect="plain">
            {{ statusLabel(scope.row.status) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="负责人 ID" width="96">
        <template #default="scope">{{ scope.row.ownerId ?? '—' }}</template>
      </el-table-column>
      <el-table-column v-if="canEdit" label="操作" width="140" fixed="right">
        <template #default="scope">
          <div class="table-actions">
            <el-button size="small" @click="openEdit(scope.row)">编辑</el-button>
            <el-button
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

    <el-dialog
      v-model="dialogVisible"
      :title="dialogMode === 'create' ? '新建需求' : '编辑需求'"
      width="540px"
      :close-on-click-modal="false"
    >
      <form class="dialog-form" @submit.prevent="submit">
        <div class="form-row">
          <label class="field">
            <span>需求编号 code <em>*</em></span>
            <el-input v-model="form.code" :disabled="dialogMode === 'edit'" placeholder="如 REQ-001" maxlength="64" />
          </label>
          <label class="field">
            <span>状态</span>
            <el-select v-model="form.status" style="width: 100%">
              <el-option v-for="opt in STATUS_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
          </label>
        </div>
        <label class="field">
          <span>标题 <em>*</em></span>
          <el-input v-model="form.title" placeholder="需求标题" maxlength="200" />
        </label>
        <label class="field">
          <span>描述</span>
          <el-input v-model="form.description" type="textarea" :rows="4" placeholder="需求背景、验收标准等" />
        </label>
        <label v-if="dialogMode === 'create'" class="field">
          <span>负责人 ID（可选）</span>
          <el-input v-model="form.ownerId" placeholder="用户 ID（正整数）" />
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
  color: var(--dwm-primary);
  font-style: normal;
}
</style>
