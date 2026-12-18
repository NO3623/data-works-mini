<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { ConnectionPayload, ConnectionView } from '@/types/api'
import * as connectionApi from '@/api/connections'
import { useTeamStore } from '@/stores/team'
import { ApiError, describeError } from '@/utils/http'
import { roleLabel } from '@/utils/labels'

const teamStore = useTeamStore()

const items = ref<ConnectionView[]>([])
const loading = ref(false)
const loadError = ref('')
const testingId = ref<number | null>(null)
const deletingId = ref<number | null>(null)
const testResults = reactive<Record<number, { ok: boolean; text: string; at: number }>>({})

const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const editingId = ref<number | null>(null)
const saving = ref(false)
const formError = ref('')
const extraParamsText = ref('{}')
const form = reactive({
  name: '',
  jdbcUrl: '',
  username: '',
  password: '',
  maxConcurrency: 1,
  enabled: true,
})

const canManage = computed(() => teamStore.can('OWNER'))
const canView = computed(() => teamStore.can('VIEWER'))
const teamId = computed(() => teamStore.currentTeamId)

const hostHint = '示例：jdbc:hive2://host.docker.internal:10000/default（仅允许服务端白名单内的主机端口）'

onMounted(async () => {
  await reload()
})

async function reload(): Promise<void> {
  if (teamId.value === null) return
  loading.value = true
  loadError.value = ''
  try {
    items.value = await connectionApi.listConnections(teamId.value)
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
  form.jdbcUrl = 'jdbc:hive2://host.docker.internal:10000/default'
  form.username = ''
  form.password = ''
  form.maxConcurrency = 1
  form.enabled = true
  extraParamsText.value = '{}'
  formError.value = ''
  dialogVisible.value = true
}

function openEdit(item: ConnectionView): void {
  dialogMode.value = 'edit'
  editingId.value = item.id
  form.name = item.name
  form.jdbcUrl = item.jdbcUrl
  form.username = item.username ?? ''
  form.password = ''
  form.maxConcurrency = item.maxConcurrency || 1
  form.enabled = item.enabled
  extraParamsText.value = JSON.stringify(item.extraParams ?? {}, null, 2)
  formError.value = ''
  dialogVisible.value = true
}

function parseExtraParams(): Record<string, unknown> | null {
  const text = extraParamsText.value.trim()
  if (!text) return {}
  try {
    const parsed: unknown = JSON.parse(text)
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      formError.value = '附加参数必须是 JSON 对象，例如 {"transportMode":"binary"}'
      return null
    }
    return parsed as Record<string, unknown>
  } catch {
    formError.value = '附加参数不是合法的 JSON'
    return null
  }
}

async function submit(): Promise<void> {
  formError.value = ''
  if (teamId.value === null) return
  const name = form.name.trim()
  const jdbcUrl = form.jdbcUrl.trim()
  if (!name) {
    formError.value = '请填写连接名称'
    return
  }
  if (!jdbcUrl.toLowerCase().startsWith('jdbc:hive2://')) {
    formError.value = 'JDBC URL 必须以 jdbc:hive2:// 开头'
    return
  }
  const extraParams = parseExtraParams()
  if (extraParams === null) return

  const payload: ConnectionPayload = {
    name,
    jdbcUrl,
    username: form.username.trim() || null,
    extraParams,
    enabled: form.enabled,
    maxConcurrency: form.maxConcurrency,
  }
  if (form.password) payload.password = form.password

  saving.value = true
  try {
    if (dialogMode.value === 'create') {
      await connectionApi.createConnection(teamId.value, payload)
      ElMessage.success('连接已创建，凭据已加密存储')
    } else if (editingId.value !== null) {
      if (!form.password) delete payload.password
      await connectionApi.updateConnection(teamId.value, editingId.value, payload)
      ElMessage.success('连接已更新')
    }
    dialogVisible.value = false
    await reload()
  } catch (error) {
    if (error instanceof ApiError && error.code === 'REENCRYPT_IN_PROGRESS') {
      formError.value = '密钥重加密进行中（409）：期间禁止创建或修改连接，请等待重加密完成后重试。'
    } else {
      formError.value = describeError(error)
    }
  } finally {
    saving.value = false
  }
}

async function runTest(item: ConnectionView): Promise<void> {
  if (teamId.value === null) return
  testingId.value = item.id
  try {
    const reachable = await connectionApi.testConnection(teamId.value, item.id)
    testResults[item.id] = {
      ok: reachable,
      text: reachable ? 'UP：连接可达' : 'DOWN：连接不可达（请检查 Hive 是否启动、地址与凭据）',
      at: Date.now(),
    }
    if (reachable) ElMessage.success(`连接「${item.name}」测试通过（UP）`)
    else ElMessage.warning(`连接「${item.name}」测试未通过（DOWN）`)
  } catch (error) {
    testResults[item.id] = { ok: false, text: describeError(error), at: Date.now() }
    ElMessage.error(describeError(error))
  } finally {
    testingId.value = null
  }
}

async function remove(item: ConnectionView): Promise<void> {
  if (teamId.value === null) return
  try {
    await ElMessageBox.confirm(
      `确认删除连接「${item.name}」？删除后不可恢复；仍被代码库/作业 DAG 引用的连接将导致相关任务执行失败。`,
      '删除连接',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  deletingId.value = item.id
  try {
    await connectionApi.deleteConnection(teamId.value, item.id)
    ElMessage.success('连接已删除')
    await reload()
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    deletingId.value = null
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1 class="page-title">连接管理</h1>
        <p class="page-subtitle">
          管理当前团队的 Hive 连接（HS2）。密码只写不回显，服务端使用主密钥加密存储；测试连接会实际解密并尝试建立 JDBC 连接。
        </p>
      </div>
      <div class="page-actions">
        <el-button :loading="loading" @click="reload">刷新</el-button>
        <el-button v-if="canManage" type="primary" @click="openCreate">新建连接</el-button>
      </div>
    </div>

    <div v-if="!canManage" class="hint-box info">
      仅团队所有者（OWNER）或平台 ADMIN 可以新建、编辑、删除连接；当前你的有效角色为
      {{ teamStore.isAdmin ? '平台 ADMIN（视同 OWNER）' : roleLabel(teamStore.currentRole) }}（可查看与测试连接）。
    </div>

    <div v-if="loadError" class="hint-box danger">
      {{ loadError }}
      <el-button link type="primary" @click="reload">重试</el-button>
    </div>

    <div class="panel">
      <div class="panel-title">
        <span>连接列表 <span class="sub">共 {{ items.length }} 个</span></span>
        <span class="muted" style="font-size: 12px">凭据加密存储 · 密码不回显 · 修改时留空表示保持原密码</span>
      </div>
      <el-table v-loading="loading" :data="items" border size="small" :empty-text="canView ? '暂无连接，点击右上角「新建连接」开始' : '无权查看'">
        <el-table-column prop="id" label="ID" width="64" />
        <el-table-column label="名称" min-width="150">
          <template #default="scope">
            <div style="font-weight: 600">{{ scope.row.name }}</div>
            <div class="muted" style="font-size: 12px">{{ scope.row.description || '' }}</div>
          </template>
        </el-table-column>
        <el-table-column label="JDBC URL" min-width="280">
          <template #default="scope">
            <div class="mono pre-wrap">{{ scope.row.jdbcUrl }}</div>
            <div class="muted" style="font-size: 11.5px">clusterRef: {{ scope.row.clusterRef }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="username" label="用户名" width="100">
          <template #default="scope">{{ scope.row.username || '—' }}</template>
        </el-table-column>
        <el-table-column label="密码" width="96">
          <template #default="scope">
            <el-tag v-if="scope.row.passwordSet" type="success" size="small" effect="plain">已设置</el-tag>
            <el-tag v-else type="info" size="small" effect="plain">未设置</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="并发上限" width="86" align="center">
          <template #default="scope">{{ scope.row.maxConcurrency }}</template>
        </el-table-column>
        <el-table-column label="状态" width="86">
          <template #default="scope">
            <el-tag :type="scope.row.enabled ? 'success' : 'info'" size="small" effect="plain">
              {{ scope.row.enabled ? '启用' : '停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="最近测试" min-width="170">
          <template #default="scope">
            <template v-if="testResults[scope.row.id]">
              <el-tag :type="testResults[scope.row.id].ok ? 'success' : 'danger'" size="small" effect="plain">
                {{ testResults[scope.row.id].ok ? 'UP' : 'DOWN' }}
              </el-tag>
              <div class="test-text" :class="testResults[scope.row.id].ok ? 'ok' : 'bad'">
                {{ testResults[scope.row.id].text }}
              </div>
            </template>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="200" fixed="right">
          <template #default="scope">
            <div class="table-actions">
              <el-button size="small" :loading="testingId === scope.row.id" @click="runTest(scope.row)">测试</el-button>
              <template v-if="canManage">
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
              </template>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div class="panel">
      <div class="panel-title">填写提示</div>
      <div class="tips">
        <div>· JDBC URL 仅允许 <code>jdbc:hive2://</code> 协议，且不得内嵌 username / password 等敏感参数（敏感参数需填写在专用凭据字段）。</div>
        <div>· 主机端口需在服务端白名单（<code>dwm.connections.allowed-hosts</code>）内，否则返回 400 <code>HOST_NOT_ALLOWED</code>。</div>
        <div>· 密钥重加密进行期间创建/修改连接会返回 409 <code>REENCRYPT_IN_PROGRESS</code>，请稍后重试。</div>
        <div>· 连接修改/删除后，元数据缓存会立即失效；连接的新增、修改、删除均记录审计日志。</div>
      </div>
    </div>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogMode === 'create' ? '新建连接' : '编辑连接'"
      width="600px"
      :close-on-click-modal="false"
    >
      <form class="dialog-form" @submit.prevent="submit">
        <div class="form-row">
          <label class="field">
            <span>连接名称 <em>*</em></span>
            <el-input v-model="form.name" placeholder="例如：hive-minicluster" maxlength="128" />
          </label>
          <label class="field" style="max-width: 180px">
            <span>最大并发（1–3）</span>
            <el-input-number v-model="form.maxConcurrency" :min="1" :max="3" style="width: 100%" />
          </label>
        </div>
        <label class="field">
          <span>JDBC URL <em>*</em></span>
          <el-input v-model="form.jdbcUrl" placeholder="jdbc:hive2://host.docker.internal:10000/default" />
          <span class="field-tip">{{ hostHint }}</span>
        </label>
        <div class="form-row">
          <label class="field">
            <span>用户名</span>
            <el-input v-model="form.username" placeholder="Hive 用户名（可选）" autocomplete="off" />
          </label>
          <label class="field">
            <span>{{ dialogMode === 'create' ? '密码' : '新密码（留空不修改）' }}</span>
            <el-input
              v-model="form.password"
              type="password"
              show-password
              autocomplete="new-password"
              :placeholder="dialogMode === 'create' ? 'Hive 密码（可选）' : '留空表示保持原密码不变'"
            />
          </label>
        </div>
        <div class="hint-box info">
          密码只写不回显：编辑时不会展示原密码，留空表示保持原密码；服务端使用主密钥加密后存储（当前密钥版本见列表接口返回的 keyVersion）。
        </div>
        <label class="field">
          <span>启用</span>
          <el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" />
        </label>
        <label class="field">
          <span>附加参数（JSON 对象，可选）</span>
          <el-input v-model="extraParamsText" type="textarea" :rows="3" class="mono" placeholder='{"key":"value"}' />
          <span class="field-tip">不得包含 password / username / token / secret 等敏感键（会被服务端 400 拒绝）</span>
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
.tips {
  font-size: 13px;
  color: var(--dwm-text-secondary);
  line-height: 1.9;
}

.tips code {
  background: #eef2f7;
  padding: 1px 5px;
  border-radius: 4px;
  font-size: 12px;
}

.test-text {
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.5;
  white-space: normal;
}

.test-text.ok {
  color: #15803d;
}

.test-text.bad {
  color: #b42318;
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
  color: #dc2626;
  font-style: normal;
}

.field-tip {
  font-size: 12px;
  color: var(--dwm-text-muted);
}
</style>
