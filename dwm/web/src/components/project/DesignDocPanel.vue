<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { DesignDoc, Requirement } from '@/types/api'
import * as projectApi from '@/api/projects'
import MarkdownPreview from '@/components/MarkdownPreview.vue'
import SqlEditor from '@/components/SqlEditor.vue'
import { describeError } from '@/utils/http'

const props = defineProps<{
  teamId: number
  projectId: number
  canEdit: boolean
  requirements: Requirement[]
}>()

const DOC_TYPE_OPTIONS = [
  { value: 'DESIGN', label: 'DESIGN 设计文档' },
  { value: 'REQUIREMENT', label: 'REQUIREMENT 需求分析' },
  { value: 'TECH', label: 'TECH 技术方案' },
  { value: 'OTHER', label: 'OTHER 其他' },
]
const DOC_STATUS_OPTIONS = [
  { value: 'DRAFT', label: 'DRAFT 草稿' },
  { value: 'REVIEW', label: 'REVIEW 评审中' },
  { value: 'PUBLISHED', label: 'PUBLISHED 已发布' },
  { value: 'ARCHIVED', label: 'ARCHIVED 已归档' },
]

const docs = ref<DesignDoc[]>([])
const loading = ref(false)
const loadError = ref('')

const selectedId = ref<number | null>(null)
const content = ref('')
const savedContent = ref('')
const editorVersionNo = ref(0)
const editorLoading = ref(false)
const editorError = ref('')
const saving = ref(false)

const viewMode = ref<'split' | 'edit' | 'preview'>('split')

const versionViewNo = ref(1)
const versionContent = ref('')
const versionLoading = ref(false)
const versionError = ref('')
const rollingBack = ref(false)

const createVisible = ref(false)
const creating = ref(false)
const createError = ref('')
const createForm = reactive({
  title: '',
  docType: 'DESIGN',
  status: 'DRAFT',
  requirementId: '' as string,
  content: '# 标题\n\n在此编写 Markdown 设计文档。\n',
})

const selectedDoc = computed(() => docs.value.find((doc) => doc.id === selectedId.value) ?? null)
const dirty = computed(() => content.value !== savedContent.value)
const versionOptions = computed(() => {
  const max = selectedDoc.value?.latestVersionNo ?? 0
  const list: number[] = []
  for (let i = max; i >= 1; i -= 1) list.push(i)
  return list
})

function docTypeLabel(value: string | null): string {
  if (!value) return '—'
  const found = DOC_TYPE_OPTIONS.find((item) => item.value === value)
  return found ? found.label : value
}

function docStatusType(value: string): 'success' | 'info' | 'warning' | 'primary' {
  if (value === 'PUBLISHED') return 'success'
  if (value === 'ARCHIVED') return 'info'
  if (value === 'REVIEW') return 'warning'
  return 'primary'
}

onMounted(async () => {
  await loadDocs()
})

async function loadDocs(keepSelection = true): Promise<DesignDoc[]> {
  loading.value = true
  loadError.value = ''
  try {
    const list = await projectApi.listDesignDocs(props.teamId, props.projectId)
    docs.value = list
    if (keepSelection && selectedId.value !== null && list.some((doc) => doc.id === selectedId.value)) {
      // 保留当前选择
    } else if (list.length > 0) {
      await selectDoc(list[0])
    } else {
      selectedId.value = null
      content.value = ''
      savedContent.value = ''
      versionContent.value = ''
    }
    return list
  } catch (error) {
    loadError.value = describeError(error)
    return []
  } finally {
    loading.value = false
  }
}

async function selectDoc(doc: DesignDoc): Promise<void> {
  selectedId.value = doc.id
  editorError.value = ''
  versionError.value = ''
  const latest = Math.max(1, doc.latestVersionNo || 1)
  versionViewNo.value = latest
  await Promise.all([loadEditorContent(doc.id, latest), loadVersionContent(doc.id, latest)])
}

async function loadEditorContent(docId: number, versionNo: number): Promise<void> {
  editorLoading.value = true
  editorError.value = ''
  try {
    const version = await projectApi.getDesignDocVersion(props.teamId, props.projectId, docId, versionNo)
    if (selectedId.value !== docId) return
    content.value = version.content ?? ''
    savedContent.value = version.content ?? ''
    editorVersionNo.value = version.versionNo
  } catch (error) {
    editorError.value = describeError(error)
  } finally {
    editorLoading.value = false
  }
}

async function loadVersionContent(docId: number, versionNo: number): Promise<void> {
  versionLoading.value = true
  versionError.value = ''
  try {
    const version = await projectApi.getDesignDocVersion(props.teamId, props.projectId, docId, versionNo)
    if (selectedId.value !== docId) return
    versionContent.value = version.content ?? ''
  } catch (error) {
    versionError.value = describeError(error)
  } finally {
    versionLoading.value = false
  }
}

async function handleVersionChange(versionNo: number): Promise<void> {
  if (selectedId.value === null) return
  versionViewNo.value = versionNo
  await loadVersionContent(selectedId.value, versionNo)
}

async function saveVersion(): Promise<void> {
  if (selectedId.value === null) return
  if (!content.value.trim()) {
    ElMessage.warning('文档内容不能为空')
    return
  }
  saving.value = true
  try {
    const version = await projectApi.saveDesignDocVersion(props.teamId, props.projectId, selectedId.value, content.value)
    ElMessage.success(`已保存为版本 v${version.versionNo}`)
    savedContent.value = content.value
    editorVersionNo.value = version.versionNo
    await loadDocs(true)
    versionViewNo.value = version.versionNo
    await loadVersionContent(selectedId.value, version.versionNo)
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    saving.value = false
  }
}

async function rollback(versionNo: number): Promise<void> {
  if (selectedId.value === null) return
  try {
    await ElMessageBox.confirm(
      `确认回滚设计文档到版本 v${versionNo}？回滚会以 v${versionNo} 的内容生成一个新版本，历史版本仍保留。`,
      '回滚设计文档',
      { confirmButtonText: '确认回滚', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  rollingBack.value = true
  try {
    const version = await projectApi.rollbackDesignDoc(props.teamId, props.projectId, selectedId.value, versionNo)
    ElMessage.success(`已回滚，生成新版本 v${version.versionNo}`)
    await loadDocs(true)
    if (selectedDoc.value) await selectDoc(selectedDoc.value)
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    rollingBack.value = false
  }
}

function openCreate(): void {
  createForm.title = ''
  createForm.docType = 'DESIGN'
  createForm.status = 'DRAFT'
  createForm.requirementId = ''
  createForm.content = '# 标题\n\n在此编写 Markdown 设计文档。\n'
  createError.value = ''
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  createError.value = ''
  const title = createForm.title.trim()
  if (!title) {
    createError.value = '请填写文档标题'
    return
  }
  if (!createForm.content.trim()) {
    createError.value = '文档初始内容不能为空'
    return
  }
  let requirementId: number | null = null
  if (createForm.requirementId !== '') {
    requirementId = Number(createForm.requirementId)
  }
  creating.value = true
  try {
    const created = await projectApi.createDesignDoc(props.teamId, props.projectId, {
      title,
      docType: createForm.docType,
      status: createForm.status,
      requirementId,
      content: createForm.content,
    })
    createVisible.value = false
    ElMessage.success('设计文档已创建（初始内容保存为 v1）')
    await loadDocs(false)
    const target = docs.value.find((doc) => doc.id === created.id)
    if (target) await selectDoc(target)
  } catch (error) {
    createError.value = describeError(error)
  } finally {
    creating.value = false
  }
}
</script>

<template>
  <div class="doc-panel">
    <div class="panel doc-list">
      <div class="panel-title">
        <span>设计文档 <span class="sub">{{ docs.length }} 篇</span></span>
        <el-button v-if="canEdit" type="primary" size="small" @click="openCreate">新建</el-button>
      </div>
      <div v-if="loadError" class="hint-box danger">
        {{ loadError }}
        <el-button link type="primary" @click="loadDocs()">重试</el-button>
      </div>
      <div v-loading="loading" class="doc-items">
        <div v-if="!loading && docs.length === 0" class="muted doc-empty">暂无设计文档</div>
        <div
          v-for="doc in docs"
          :key="doc.id"
          class="doc-item"
          :class="{ active: doc.id === selectedId }"
          @click="selectDoc(doc)"
        >
          <div class="doc-item-title">{{ doc.title }}</div>
          <div class="doc-item-meta">
            <el-tag size="small" :type="docStatusType(doc.status)" effect="plain">{{ doc.status }}</el-tag>
            <span>v{{ doc.latestVersionNo }}</span>
          </div>
          <div class="doc-item-type muted">{{ docTypeLabel(doc.docType) }}</div>
        </div>
      </div>
    </div>

    <div class="panel doc-main">
      <template v-if="selectedDoc">
        <div class="doc-head">
          <div>
            <div class="doc-title">{{ selectedDoc.title }}</div>
            <div class="doc-meta muted">
              ID {{ selectedDoc.id }} · 当前编辑基于 v{{ editorVersionNo || '—' }} · 最新版本 v{{ selectedDoc.latestVersionNo }}
              <span v-if="dirty" class="dirty-flag">有未保存的修改</span>
            </div>
          </div>
          <div class="doc-actions">
            <el-radio-group v-model="viewMode" size="small">
              <el-radio-button value="split">分栏</el-radio-button>
              <el-radio-button value="edit">编辑</el-radio-button>
              <el-radio-button value="preview">预览</el-radio-button>
            </el-radio-group>
            <el-button
              v-if="canEdit"
              type="primary"
              size="small"
              :loading="saving"
              :disabled="editorLoading || !dirty"
              @click="saveVersion"
            >
              保存为新版本
            </el-button>
          </div>
        </div>

        <div v-if="editorError" class="hint-box danger">{{ editorError }}</div>

        <div v-loading="editorLoading" class="doc-editor">
          <div v-if="viewMode !== 'preview'" class="doc-edit-pane">
            <SqlEditor
              v-model="content"
              :readonly="!canEdit"
              :rows="20"
              :min-height="460"
              placeholder="使用 Markdown 编写设计文档（支持标题、列表、代码块、粗体、引用等）"
            />
          </div>
          <div v-if="viewMode !== 'edit'" class="doc-preview-pane">
            <div class="pane-label">预览（安全渲染，不执行原始 HTML）</div>
            <MarkdownPreview :source="content" empty-text="暂无内容可预览" />
          </div>
        </div>

        <div class="version-panel">
          <div class="version-head">
            <div class="panel-title" style="margin: 0">
              <span>版本历史与预览</span>
            </div>
            <div class="toolbar">
              <span class="muted" style="font-size: 12px">选择版本号</span>
              <el-select
                :model-value="versionViewNo"
                size="small"
                style="width: 110px"
                :loading="versionLoading"
                @change="handleVersionChange"
              >
                <el-option v-for="no in versionOptions" :key="no" :label="`v${no}${no === selectedDoc.latestVersionNo ? '（最新）' : ''}`" :value="no" />
              </el-select>
              <el-button
                v-if="canEdit"
                size="small"
                type="warning"
                plain
                :loading="rollingBack"
                :disabled="versionViewNo === selectedDoc.latestVersionNo"
                @click="rollback(versionViewNo)"
              >
                回滚到 v{{ versionViewNo }}
              </el-button>
            </div>
          </div>
          <div v-if="versionError" class="hint-box danger">{{ versionError }}</div>
          <div v-loading="versionLoading" class="version-body">
            <div class="pane-label">版本 v{{ versionViewNo }} 内容预览（只读）</div>
            <MarkdownPreview :source="versionContent" empty-text="该版本暂无内容" />
          </div>
        </div>
      </template>
      <el-empty v-else description="请选择左侧设计文档，或新建一篇设计文档" />
    </div>

    <el-dialog v-model="createVisible" title="新建设计文档" width="620px" :close-on-click-modal="false">
      <form class="dialog-form" @submit.prevent="submitCreate">
        <div class="form-row">
          <label class="field">
            <span>文档标题 <em>*</em></span>
            <el-input v-model="createForm.title" maxlength="200" placeholder="例如：销售日报设计文档" />
          </label>
          <label class="field">
            <span>关联需求（可选）</span>
            <el-select v-model="createForm.requirementId" clearable placeholder="不关联" style="width: 100%">
              <el-option
                v-for="req in requirements"
                :key="req.id"
                :label="`${req.code} · ${req.title}`"
                :value="String(req.id)"
              />
            </el-select>
          </label>
        </div>
        <div class="form-row">
          <label class="field">
            <span>文档类型</span>
            <el-select v-model="createForm.docType" style="width: 100%">
              <el-option v-for="opt in DOC_TYPE_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
          </label>
          <label class="field">
            <span>状态</span>
            <el-select v-model="createForm.status" style="width: 100%">
              <el-option v-for="opt in DOC_STATUS_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
          </label>
        </div>
        <label class="field">
          <span>初始内容（Markdown）<em>*</em></span>
          <SqlEditor v-model="createForm.content" :rows="10" :min-height="220" :show-meta="false" placeholder="写入初始 Markdown 内容" />
        </label>
        <div v-if="createError" class="hint-box danger">{{ createError }}</div>
      </form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.doc-panel {
  display: grid;
  grid-template-columns: 250px 1fr;
  gap: 14px;
  align-items: start;
}

.doc-list {
  padding: 12px;
}

.doc-items {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-height: 80px;
  max-height: 620px;
  overflow: auto;
}

.doc-empty {
  padding: 18px 0;
  text-align: center;
  font-size: 13px;
}

.doc-item {
  padding: 8px 10px;
  border: 1px solid var(--dwm-border);
  border-radius: var(--dwm-radius);
  background: var(--dwm-panel);
  cursor: pointer;
  transition: all 0.15s ease;
}

.doc-item:hover {
  border-color: var(--dwm-border-strong);
  background: var(--dwm-panel-alt);
}

.doc-item.active {
  border-color: var(--dwm-primary);
  background: var(--dwm-primary-soft);
  box-shadow: inset 3px 0 0 var(--dwm-primary);
}

.doc-item-title {
  font-weight: 600;
  font-size: 13px;
  line-height: 1.4;
  margin-bottom: 4px;
  word-break: break-word;
}

.doc-item-meta {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 11.5px;
  color: var(--dwm-text-secondary);
}

.doc-item-type {
  font-size: 11.5px;
  margin-top: 2px;
}

.doc-main {
  min-width: 0;
}

.doc-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}

.doc-title {
  font-size: 17px;
  font-weight: 700;
  font-family: var(--dwm-font-display);
}

.doc-meta {
  font-size: 12px;
  margin-top: 2px;
}

.dirty-flag {
  margin-left: 8px;
  color: #8a5600;
  background: #fbf1d8;
  border: 1px solid #e4c98f;
  border-radius: 4px;
  padding: 0 6px;
  font-weight: 600;
}

.doc-actions {
  display: flex;
  align-items: center;
  gap: 10px;
}

.doc-editor {
  display: flex;
  gap: 12px;
  align-items: stretch;
}

.doc-edit-pane {
  flex: 1;
  min-width: 0;
}

.doc-preview-pane {
  flex: 1;
  min-width: 0;
  border: 1px solid var(--dwm-border);
  border-radius: var(--dwm-radius);
  padding: 10px 14px;
  background: var(--dwm-panel);
  max-height: 540px;
  overflow: auto;
}

.pane-label {
  font-size: 11.5px;
  color: var(--dwm-text-muted);
  margin-bottom: 6px;
}

.version-panel {
  margin-top: 14px;
  border-top: 1px dashed var(--dwm-border-strong);
  padding-top: 12px;
}

.version-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
  flex-wrap: wrap;
}

.version-body {
  border: 1px solid var(--dwm-border);
  border-radius: var(--dwm-radius);
  padding: 10px 14px;
  background: var(--dwm-panel-alt);
  max-height: 300px;
  overflow: auto;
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
  color: var(--dwm-primary);
  font-style: normal;
}
</style>
