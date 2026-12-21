<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { ConnectionView, DagView, HqlScript, SaveDagPayload, SaveDagNode } from '@/types/api'
import * as dagApi from '@/api/dag'
import SqlEditor from '@/components/SqlEditor.vue'
import { describeError } from '@/utils/http'
import { FAILURE_POLICY_LABEL } from '@/utils/labels'

const props = defineProps<{
  modelValue: boolean
  teamId: number
  projectId: number
  repositoryId: number
  dag: DagView | null
  scripts: HqlScript[]
  connections: ConnectionView[]
}>()

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void
  (e: 'saved', dag: DagView): void
}>()

interface NodeForm {
  key: number
  name: string
  mode: 'sql' | 'script'
  scriptId: number | null
  scriptVersion: number | null
  sqlText: string
  priority: number
  connectionId: number | null
}

interface EdgeForm {
  key: number
  from: string
  to: string
}

let uid = 1
const nextKey = (): number => uid++

const visible = computed({
  get: () => props.modelValue,
  set: (value: boolean) => emit('update:modelValue', value),
})

const form = reactive({
  name: '',
  failurePolicy: 'STOP_ON_FAILURE',
  timeoutSec: null as number | null,
  maxParallel: 1,
  enabled: true,
  nodes: [] as NodeForm[],
  edges: [] as EdgeForm[],
})

const saving = ref(false)
const errorText = ref('')
const expandedSqlKey = ref<number | null>(null)

const isEdit = computed(() => props.dag !== null)
const MAX_NODES = 50
const MAX_DEPTH = 20

const nodeNames = computed(() => form.nodes.map((node) => node.name.trim()).filter((name) => name.length > 0))

const localChecks = computed<string[]>(() => {
  const warnings: string[] = []
  const names = form.nodes.map((node) => node.name.trim())
  if (form.nodes.length === 0) warnings.push('至少需要 1 个节点')
  if (form.nodes.length > MAX_NODES) warnings.push(`节点数超过上限 ${MAX_NODES}`)
  const seen = new Set<string>()
  const dup = new Set<string>()
  for (const name of names) {
    if (!name) continue
    if (seen.has(name)) dup.add(name)
    seen.add(name)
  }
  if (dup.size > 0) warnings.push(`节点名称重复：${Array.from(dup).join('、')}`)
  for (const edge of form.edges) {
    if (!edge.from || !edge.to) warnings.push('存在未填写完整端点（from / to）的依赖边')
    else if (!seen.has(edge.from) || !seen.has(edge.to)) warnings.push(`依赖边 ${edge.from} → ${edge.to} 引用了不存在的节点`)
    else if (edge.from === edge.to) warnings.push(`节点 ${edge.from} 不能依赖自身`)
  }
  // 轻量环检测（Kahn）：以后端校验为准
  const validNames = Array.from(new Set(names.filter((n) => n.length > 0)))
  const indegree = new Map<string, number>()
  const out = new Map<string, string[]>()
  for (const name of validNames) {
    indegree.set(name, 0)
    out.set(name, [])
  }
  for (const edge of form.edges) {
    if (!indegree.has(edge.from) || !indegree.has(edge.to) || edge.from === edge.to) continue
    out.get(edge.from)?.push(edge.to)
    indegree.set(edge.to, (indegree.get(edge.to) ?? 0) + 1)
  }
  const queue: string[] = validNames.filter((name) => (indegree.get(name) ?? 0) === 0)
  let visited = 0
  while (queue.length > 0) {
    const current = queue.shift() as string
    visited += 1
    for (const next of out.get(current) ?? []) {
      const deg = (indegree.get(next) ?? 0) - 1
      indegree.set(next, deg)
      if (deg === 0) queue.push(next)
    }
  }
  if (validNames.length > 0 && visited < validNames.length) warnings.push('依赖关系存在环，请检查节点依赖')
  // 依赖链深度（最长路径层数）
  if (validNames.length > 0 && visited === validNames.length) {
    const depth = new Map<string, number>()
    const inMap = new Map<string, string[]>()
    for (const name of validNames) {
      depth.set(name, 1)
      inMap.set(name, [])
    }
    for (const edge of form.edges) {
      if (!inMap.has(edge.to) || !inMap.has(edge.from)) continue
      inMap.get(edge.to)?.push(edge.from)
    }
    for (const name of queueOrder(validNames, inMap)) {
      for (const prev of inMap.get(name) ?? []) {
        depth.set(name, Math.max(depth.get(name) ?? 1, (depth.get(prev) ?? 1) + 1))
      }
    }
    const maxDepth = Math.max(0, ...Array.from(depth.values()))
    if (maxDepth > MAX_DEPTH) warnings.push(`依赖链深度 ${maxDepth} 超过上限 ${MAX_DEPTH}`)
  }
  return warnings
})

function queueOrder(names: string[], inMap: Map<string, string[]>): string[] {
  const depth = new Map<string, number>()
  for (const name of names) depth.set(name, 1)
  // 迭代松弛（DAG 已确认无环）
  for (let round = 0; round < names.length; round += 1) {
    let changed = false
    for (const name of names) {
      for (const prev of inMap.get(name) ?? []) {
        const candidate = (depth.get(prev) ?? 1) + 1
        if (candidate > (depth.get(name) ?? 1)) {
          depth.set(name, candidate)
          changed = true
        }
      }
    }
    if (!changed) break
  }
  return names
    .slice()
    .sort((a, b) => (depth.get(a) ?? 1) - (depth.get(b) ?? 1))
}

function resetForm(): void {
  errorText.value = ''
  expandedSqlKey.value = null
  if (props.dag) {
    const dag = props.dag
    form.name = dag.name
    form.failurePolicy = dag.failurePolicy || 'STOP_ON_FAILURE'
    form.timeoutSec = dag.timeoutSec
    form.maxParallel = dag.maxParallel || 1
    form.enabled = dag.enabled
    form.nodes = dag.nodes
      .slice()
      .sort((a, b) => a.orderIndex - b.orderIndex || a.id - b.id)
      .map((node) => ({
        key: nextKey(),
        name: node.name,
        mode: node.scriptId !== null && node.scriptId !== undefined ? 'script' : 'sql',
        scriptId: node.scriptId ?? null,
        scriptVersion: node.scriptVersion ?? null,
        sqlText: node.sqlText ?? '',
        priority: node.priority ?? 0,
        connectionId: node.connectionId ?? null,
      }))
    form.edges = dag.edges.map((edge) => ({
      key: nextKey(),
      from: edge.from ?? '',
      to: edge.to ?? '',
    }))
  } else {
    form.name = ''
    form.failurePolicy = 'STOP_ON_FAILURE'
    form.timeoutSec = null
    form.maxParallel = 1
    form.enabled = true
    form.nodes = []
    form.edges = []
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (open) resetForm()
  },
)

function addNode(): void {
  form.nodes.push({
    key: nextKey(),
    name: `node_${form.nodes.length + 1}`,
    mode: 'sql',
    scriptId: null,
    scriptVersion: null,
    sqlText: '',
    priority: 0,
    connectionId: props.connections.length > 0 ? props.connections[0].id : null,
  })
  expandedSqlKey.value = form.nodes[form.nodes.length - 1].key
}

function removeNode(index: number): void {
  const removed = form.nodes[index]
  form.nodes.splice(index, 1)
  if (removed) {
    form.edges = form.edges.filter((edge) => edge.from !== removed.name && edge.to !== removed.name)
  }
}

function addEdge(): void {
  form.edges.push({ key: nextKey(), from: '', to: '' })
}

function removeEdge(index: number): void {
  form.edges.splice(index, 1)
}

function toggleSql(key: number): void {
  expandedSqlKey.value = expandedSqlKey.value === key ? null : key
}

function scriptLabel(script: HqlScript): string {
  return `${script.name}（当前 v${script.currentVersion}${script.enabled ? '' : ' · 已停用'}）`
}

function buildPayload(): SaveDagPayload | null {
  errorText.value = ''
  if (localChecks.value.length > 0) {
    errorText.value = `请先修正以下问题：${localChecks.value.join('；')}`
    return null
  }
  const nodes: SaveDagNode[] = []
  for (const node of form.nodes) {
    const name = node.name.trim()
    if (!node.connectionId) {
      errorText.value = `节点「${name}」未选择执行连接（运行前必须指定连接）`
      return null
    }
    if (node.mode === 'script') {
      if (!node.scriptId) {
        errorText.value = `节点「${name}」选择了脚本模式但未选择脚本`
        return null
      }
    } else if (!node.sqlText.trim()) {
      errorText.value = `节点「${name}」的 SQL 不能为空`
      return null
    }
    nodes.push({
      name,
      nodeType: 'HQL',
      scriptId: node.mode === 'script' ? node.scriptId : null,
      scriptVersion: node.mode === 'script' ? node.scriptVersion : null,
      sqlText: node.mode === 'sql' ? node.sqlText : null,
      params: null,
      priority: Number.isFinite(node.priority) ? Math.round(node.priority) : 0,
      connectionId: node.connectionId,
    })
  }
  return {
    name: form.name.trim(),
    failurePolicy: form.failurePolicy,
    timeoutSec: form.timeoutSec === null || Number.isNaN(form.timeoutSec) ? null : form.timeoutSec,
    maxParallel: form.maxParallel,
    enabled: form.enabled,
    nodes,
    edges: form.edges.map((edge) => ({ from: edge.from, to: edge.to })),
  }
}

async function submit(): Promise<void> {
  if (!form.name.trim()) {
    errorText.value = '请填写作业 DAG 名称'
    return
  }
  const payload = buildPayload()
  if (!payload) return
  saving.value = true
  try {
    const saved =
      props.dag === null
        ? await dagApi.createDag(props.teamId, props.projectId, props.repositoryId, payload)
        : await dagApi.updateDag(props.teamId, props.projectId, props.repositoryId, props.dag.id, payload)
    ElMessage.success(props.dag === null ? '作业 DAG 已创建' : `作业 DAG 已更新（版本 v${saved.version}）`)
    emit('saved', saved)
    visible.value = false
  } catch (error) {
    errorText.value = describeError(error)
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    :title="isEdit ? `编辑作业 DAG：${dag?.name ?? ''}` : '新建作业 DAG'"
    width="940px"
    top="4vh"
    :close-on-click-modal="false"
  >
    <div class="dag-editor">
      <div class="basic-grid">
        <label class="field">
          <span>DAG 名称 <em>*</em></span>
          <el-input v-model="form.name" maxlength="128" placeholder="例如：销售日报作业" />
        </label>
        <label class="field">
          <span>失败策略</span>
          <el-select v-model="form.failurePolicy" style="width: 100%">
            <el-option
              v-for="(label, value) in FAILURE_POLICY_LABEL"
              :key="value"
              :label="label"
              :value="value"
            />
          </el-select>
        </label>
        <label class="field">
          <span>最大并行节点数（maxParallel）</span>
          <el-input-number v-model="form.maxParallel" :min="1" :max="50" style="width: 100%" />
        </label>
        <label class="field">
          <span>超时秒数（可选）</span>
          <el-input-number v-model="form.timeoutSec" :min="1" :max="86400" :value-on-clear="null" placeholder="不限制" style="width: 100%" />
        </label>
        <label class="field">
          <span>启用状态</span>
          <el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" />
        </label>
      </div>

      <div class="section-head">
        <div class="section-title">节点（{{ form.nodes.length }} / {{ MAX_NODES }}）</div>
        <el-button size="small" type="primary" plain @click="addNode">添加节点</el-button>
      </div>

      <div v-if="form.nodes.length === 0" class="empty-hint">还没有节点：至少添加一个节点；每个节点可以使用内联 SQL 或引用代码库中的 HQL 脚本。</div>

      <div v-for="(node, index) in form.nodes" :key="node.key" class="node-card">
        <div class="node-row">
          <span class="node-index">#{{ index + 1 }}</span>
          <label class="field" style="flex: 1.2">
            <span>节点名称 <em>*</em></span>
            <el-input v-model="node.name" placeholder="唯一名称，如 extract_sales" maxlength="128" />
          </label>
          <label class="field" style="flex: 1">
            <span>定义方式</span>
            <el-radio-group v-model="node.mode" size="small">
              <el-radio-button value="sql">内联 SQL</el-radio-button>
              <el-radio-button value="script">引用脚本</el-radio-button>
            </el-radio-group>
          </label>
          <label class="field" style="flex: 1.3">
            <span>执行连接 <em>*</em></span>
            <el-select v-model="node.connectionId" placeholder="选择连接" style="width: 100%">
              <el-option
                v-for="conn in connections"
                :key="conn.id"
                :label="`${conn.name}${conn.enabled ? '' : '（已停用）'}`"
                :value="conn.id"
              />
            </el-select>
          </label>
        </div>

        <div v-if="node.mode === 'script'" class="node-row">
          <label class="field" style="flex: 2">
            <span>引用 HQL 脚本 <em>*</em></span>
            <el-select v-model="node.scriptId" placeholder="选择当前团队代码库中的脚本" filterable style="width: 100%">
              <el-option v-for="script in scripts" :key="script.id" :label="scriptLabel(script)" :value="script.id" />
            </el-select>
          </label>
          <label class="field" style="flex: 1">
            <span>脚本版本（留空按运行时的当前版本）</span>
            <el-input-number v-model="node.scriptVersion" :min="1" :value-on-clear="null" placeholder="当前版本" style="width: 100%" />
          </label>
          <label class="field" style="max-width: 120px">
            <span>优先级 priority</span>
            <el-input-number v-model="node.priority" :min="0" :max="9999" style="width: 100%" />
          </label>
        </div>

        <template v-else>
          <div class="node-row">
            <label class="field" style="max-width: 140px">
              <span>优先级 priority</span>
              <el-input-number v-model="node.priority" :min="0" :max="9999" style="width: 100%" />
            </label>
            <div class="field" style="flex: 1">
              <span>内联 SQL <em>*</em>（{{ node.sqlText.length }} 字符）</span>
              <div class="toolbar">
                <el-button size="small" @click="toggleSql(node.key)">
                  {{ expandedSqlKey === node.key ? '收起编辑器' : '展开编辑器' }}
                </el-button>
              </div>
            </div>
          </div>
          <SqlEditor
            v-if="expandedSqlKey === node.key"
            v-model="node.sqlText"
            :rows="8"
            :min-height="180"
            placeholder="输入该节点执行的 HQL，例如：INSERT INTO sales_daily SELECT ..."
          />
          <div v-else-if="node.sqlText.trim()" class="sql-peek mono">{{ node.sqlText.slice(0, 200) }}{{ node.sqlText.length > 200 ? '…' : '' }}</div>
        </template>

        <div class="node-foot">
          <el-button size="small" type="danger" text @click="removeNode(index)">删除节点</el-button>
        </div>
      </div>

      <div class="section-head">
        <div class="section-title">依赖边（{{ form.edges.length }}）— from → to 表示 to 依赖 from</div>
        <el-button size="small" type="primary" plain :disabled="form.nodes.length < 2" @click="addEdge">添加依赖</el-button>
      </div>

      <div v-if="form.edges.length === 0" class="empty-hint">暂无依赖：所有节点将并行（受 maxParallel 限制）执行。</div>

      <div v-for="(edge, index) in form.edges" :key="edge.key" class="edge-row">
        <el-select v-model="edge.from" placeholder="上游节点（from）" filterable style="flex: 1">
          <el-option v-for="name in nodeNames" :key="`from-${name}`" :label="name" :value="name" />
        </el-select>
        <span class="edge-arrow">→</span>
        <el-select v-model="edge.to" placeholder="下游节点（to）" filterable style="flex: 1">
          <el-option v-for="name in nodeNames" :key="`to-${name}`" :label="name" :value="name" />
        </el-select>
        <el-button size="small" type="danger" text @click="removeEdge(index)">删除</el-button>
      </div>

      <div v-if="localChecks.length > 0" class="hint-box warn">
        保存前检查：{{ localChecks.join('；') }}（最终以后端校验为准）
      </div>
      <div class="dialog-guide">
        <ul>
          <li>保存会整体替换节点与依赖并递增 DAG 版本；已有运行按触发时的快照执行，不受后续编辑影响。</li>
          <li>写入语句默认按 WRITE 分类，执行时受全局写锁与幂等性要求约束。</li>
          <li>
            失败策略：STOP_ON_FAILURE 失败即停止并跳过下游；CONTINUE_ON_FAILURE 失败后继续其他分支（可能得到「部分成功」）；PAUSE_ON_FAILURE
            失败后暂停，等待人工重试或跳过节点。
          </li>
        </ul>
      </div>
      <div v-if="errorText" class="hint-box danger">{{ errorText }}</div>
    </div>

    <template #footer>
      <el-button @click="visible = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="submit">
        {{ isEdit ? '保存修改' : '创建作业 DAG' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.dag-editor {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 68vh;
  overflow: auto;
  padding-right: 4px;
}

.basic-grid {
  display: grid;
  grid-template-columns: 1.4fr 1.4fr 1fr 1fr 0.8fr;
  gap: 10px;
  align-items: end;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 12.5px;
  color: var(--dwm-text-secondary);
}

.field em {
  color: var(--dwm-primary);
  font-style: normal;
}

.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 6px;
  padding-bottom: 4px;
  border-bottom: 1px dashed var(--dwm-border-strong);
}

.section-title {
  font-size: 13px;
  font-weight: 700;
}

.empty-hint {
  padding: 10px 12px;
  border: 1px dashed var(--dwm-border-strong);
  border-radius: var(--dwm-radius);
  color: var(--dwm-text-muted);
  font-size: 12.5px;
}

.node-card {
  border: 1px solid var(--dwm-border);
  border-radius: var(--dwm-radius);
  padding: 10px 12px;
  background: var(--dwm-panel-alt);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.node-row {
  display: flex;
  gap: 10px;
  align-items: flex-end;
  flex-wrap: wrap;
}

.node-index {
  font-weight: 700;
  font-family: var(--dwm-font-mono);
  font-size: 11.5px;
  color: var(--dwm-primary);
  background: var(--dwm-primary-soft);
  border-radius: 4px;
  padding: 2px 7px;
  margin-bottom: 4px;
}

.node-foot {
  display: flex;
  justify-content: flex-end;
}

.sql-peek {
  padding: 6px 8px 6px 10px;
  background: var(--dwm-ink);
  color: #d6d1c5;
  border-left: 3px solid var(--dwm-primary);
  border-radius: 4px;
  font-family: var(--dwm-font-mono);
  white-space: pre-wrap;
  word-break: break-all;
}

.edge-row {
  display: flex;
  align-items: center;
  gap: 8px;
}

.edge-arrow {
  color: var(--dwm-text-secondary);
  font-weight: 700;
}
</style>
