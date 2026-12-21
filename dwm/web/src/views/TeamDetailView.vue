<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { TeamRole } from '@/types/api'
import { useTeamStore } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { describeError } from '@/utils/http'
import { roleLabel } from '@/utils/labels'
import PageGuide from '@/components/PageGuide.vue'

const teamStore = useTeamStore()
const userStore = useUserStore()

const loading = ref(false)
const errorText = ref('')

const editVisible = ref(false)
const editSaving = ref(false)
const editError = ref('')
const editForm = reactive({ name: '', description: '' })

const addVisible = ref(false)
const addSaving = ref(false)
const addError = ref('')
const addForm = reactive({ userId: '', teamRole: 'VIEWER' as TeamRole })

const pauseLoading = ref(false)
const roleSavingId = ref<number | null>(null)
const removingId = ref<number | null>(null)

const team = computed(() => teamStore.currentTeam)
const canManage = computed(() => teamStore.can('OWNER'))
const canView = computed(() => teamStore.can('VIEWER'))

const roleOptions: TeamRole[] = ['OWNER', 'DEVELOPER', 'VIEWER']

const guideLead = computed(
  () =>
    `当前团队：${team.value?.name ?? '—'}` +
    (team.value ? `（code: ${team.value.code}，ID: ${team.value.id}）。` : '。'),
)

const guidePoints = [
  {
    term: '管理权限',
    desc: '仅团队所有者（OWNER）或平台 ADMIN 可以修改团队信息、暂停/恢复团队及管理成员。',
  },
  {
    term: '添加成员',
    desc: '成员以 userId 关联；后端未提供按用户名搜索用户的接口（用户管理接口仅平台 ADMIN 可访问），因此按用户 ID 添加，添加后角色缓存立即刷新。',
  },
  {
    term: '角色说明',
    desc: 'OWNER：管理团队与全部资源；DEVELOPER：创建/编辑资产与提交执行；VIEWER：只读查看。',
  },
  {
    term: '暂停行为',
    desc: '暂停后排队中的任务不被派发（等待原因显示为「团队已暂停」），已运行任务不受影响；恢复后自动继续。',
  },
  {
    term: '执行策略',
    desc: '并发上限、队列上限等策略当前由平台统一配置，后端未提供团队级策略配置接口，本页不提供该项设置。',
  },
]

onMounted(async () => {
  await reload()
})

async function reload(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    await teamStore.refreshCurrent()
  } catch (error) {
    errorText.value = describeError(error)
  } finally {
    loading.value = false
  }
}

function openEdit(): void {
  if (!team.value) return
  editForm.name = team.value.name
  editForm.description = team.value.description ?? ''
  editError.value = ''
  editVisible.value = true
}

async function saveEdit(): Promise<void> {
  editError.value = ''
  const name = editForm.name.trim()
  if (!name) {
    editError.value = '团队名称不能为空'
    return
  }
  editSaving.value = true
  try {
    await teamStore.updateCurrent({ name, description: editForm.description.trim() })
    editVisible.value = false
    ElMessage.success('团队信息已更新')
  } catch (error) {
    editError.value = describeError(error)
  } finally {
    editSaving.value = false
  }
}

async function togglePause(): Promise<void> {
  if (!team.value) return
  const nextPaused = !team.value.paused
  try {
    await ElMessageBox.confirm(
      nextPaused
        ? '暂停后，该团队排队中的任务将不再派发，等待原因显示为「团队已暂停」；不会取消已运行任务。确认暂停团队？'
        : '恢复后，该团队排队中的任务将重新参与派发。确认恢复团队？',
      nextPaused ? '暂停团队' : '恢复团队',
      { confirmButtonText: nextPaused ? '确认暂停' : '确认恢复', cancelButtonText: '取消', type: 'warning' },
    )
  } catch {
    return
  }
  pauseLoading.value = true
  try {
    await teamStore.setPaused(nextPaused)
    ElMessage.success(nextPaused ? '团队已暂停' : '团队已恢复')
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    pauseLoading.value = false
  }
}

function openAddMember(): void {
  addForm.userId = ''
  addForm.teamRole = 'VIEWER'
  addError.value = ''
  addVisible.value = true
}

async function submitAddMember(): Promise<void> {
  addError.value = ''
  const userId = Number(addForm.userId)
  if (!Number.isInteger(userId) || userId <= 0) {
    addError.value = '请输入有效的用户 ID（正整数）'
    return
  }
  if (teamStore.members.some((member) => member.userId === userId)) {
    addError.value = '该用户已是团队成员'
    return
  }
  addSaving.value = true
  try {
    await teamStore.addMember(userId, addForm.teamRole)
    addVisible.value = false
    ElMessage.success(`已添加用户 #${userId} 为 ${roleLabel(addForm.teamRole)}`)
  } catch (error) {
    addError.value = describeError(error)
  } finally {
    addSaving.value = false
  }
}

async function changeRole(userId: number, role: TeamRole): Promise<void> {
  roleSavingId.value = userId
  try {
    await teamStore.changeMemberRole(userId, role)
    ElMessage.success(`用户 #${userId} 角色已更新为 ${roleLabel(role)}`)
  } catch (error) {
    ElMessage.error(describeError(error))
    await teamStore.refreshMembers().catch(() => undefined)
  } finally {
    roleSavingId.value = null
  }
}

async function removeMember(userId: number): Promise<void> {
  try {
    await ElMessageBox.confirm(`确认将用户 #${userId} 移出团队？移出后该用户将无法访问本团队资源。`, '移除成员', {
      confirmButtonText: '确认移除',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  removingId.value = userId
  try {
    await teamStore.removeMember(userId)
    ElMessage.success(`已移除用户 #${userId}`)
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    removingId.value = null
  }
}
</script>

<template>
  <div class="page">
    <div class="page-header">
      <div class="page-heading">
        <div class="page-eyebrow">01 / 工作台 · TEAM SETTINGS</div>
        <h1 class="page-title">团队成员与设置</h1>
      </div>
      <div class="page-actions">
        <el-button :loading="loading" @click="reload">刷新</el-button>
        <el-button v-if="canManage" @click="openEdit">编辑团队信息</el-button>
        <el-button
          v-if="canManage"
          :type="team?.paused ? 'success' : 'warning'"
          :loading="pauseLoading"
          @click="togglePause"
        >
          {{ team?.paused ? '恢复团队' : '暂停团队' }}
        </el-button>
      </div>
    </div>

    <PageGuide :lead="guideLead" :points="guidePoints" />

    <div v-if="errorText" class="hint-box danger">
      {{ errorText }}
      <el-button link type="primary" @click="reload">重试</el-button>
    </div>

    <div v-if="!canView" class="hint-box danger">你当前不是该团队的有效成员，无法查看团队设置。</div>

    <template v-else>
      <div v-if="team?.paused" class="hint-box warn">
        团队当前处于暂停状态：排队中的任务不会被派发（等待原因显示为「团队已暂停」），已运行的任务不受影响。
      </div>
      <div v-if="!canManage" class="hint-box info">
        仅团队所有者（OWNER）或平台 ADMIN 可以修改团队信息、暂停/恢复团队及管理成员；当前你的有效角色为
        {{ userStore.isAdmin ? '平台 ADMIN（视同 OWNER）' : roleLabel(teamStore.currentRole) }}。
      </div>

      <div class="split-2">
        <div class="panel">
          <div class="panel-title">团队信息</div>
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="团队 ID">{{ team?.id ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="团队 code">{{ team?.code ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="团队名称">{{ team?.name ?? '—' }}</el-descriptions-item>
            <el-descriptions-item label="描述">{{ team?.description || '—' }}</el-descriptions-item>
            <el-descriptions-item label="状态">
              <el-tag v-if="team?.paused" type="warning" effect="dark" size="small">已暂停</el-tag>
              <el-tag v-else type="success" effect="plain" size="small">运行中</el-tag>
            </el-descriptions-item>
            <el-descriptions-item label="我的有效角色">
              {{ userStore.isAdmin ? 'ADMIN（视同全部角色）' : roleLabel(teamStore.currentRole) }}
            </el-descriptions-item>
          </el-descriptions>
        </div>

        <div class="panel">
          <div class="panel-title">
            <span>成员列表 <span class="sub">共 {{ teamStore.members.length }} 人</span></span>
            <el-button v-if="canManage" type="primary" size="small" @click="openAddMember">按用户 ID 添加成员</el-button>
          </div>
          <el-table :data="teamStore.members" size="small" border :empty-text="loading ? '加载中…' : '暂无成员'">
            <el-table-column prop="userId" label="用户 ID" width="100" />
            <el-table-column label="用户名" min-width="110">
              <template #default="scope">
                <span v-if="scope.row.userId === userStore.userId">{{ userStore.username }}（我）</span>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
            <el-table-column label="团队角色" min-width="180">
              <template #default="scope">
                <el-select
                  v-if="canManage"
                  :model-value="scope.row.teamRole"
                  size="small"
                  :loading="roleSavingId === scope.row.userId"
                  style="width: 150px"
                  @change="(value: TeamRole) => changeRole(scope.row.userId, value)"
                >
                  <el-option v-for="role in roleOptions" :key="role" :label="roleLabel(role)" :value="role" />
                </el-select>
                <span v-else>{{ roleLabel(scope.row.teamRole) }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="90" v-if="canManage">
              <template #default="scope">
                <el-button
                  type="danger"
                  link
                  size="small"
                  :loading="removingId === scope.row.userId"
                  @click="removeMember(scope.row.userId)"
                >
                  移除
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>
    </template>

    <el-dialog v-model="editVisible" title="编辑团队信息" width="480px" :close-on-click-modal="false">
      <form class="dialog-form" @submit.prevent="saveEdit">
        <label class="field">
          <span>团队名称 <em>*</em></span>
          <el-input v-model="editForm.name" maxlength="128" />
        </label>
        <label class="field">
          <span>描述</span>
          <el-input v-model="editForm.description" type="textarea" :rows="3" />
        </label>
        <div v-if="editError" class="hint-box danger">{{ editError }}</div>
      </form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSaving" @click="saveEdit">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="addVisible" title="添加团队成员" width="460px" :close-on-click-modal="false">
      <div class="dialog-guide">
        <strong>按用户 ID 添加：</strong>后端未提供按用户名搜索用户的接口；添加后该用户立即获得对应团队角色。
        <ul>
          <li><strong>OWNER</strong>：管理团队与全部资源</li>
          <li><strong>DEVELOPER</strong>：创建/编辑资产与提交执行</li>
          <li><strong>VIEWER</strong>：只读查看</li>
        </ul>
      </div>
      <form class="dialog-form" @submit.prevent="submitAddMember">
        <label class="field">
          <span>用户 ID <em>*</em></span>
          <el-input v-model="addForm.userId" placeholder="请输入已注册用户的数字 ID" />
        </label>
        <label class="field">
          <span>团队角色 <em>*</em></span>
          <el-select v-model="addForm.teamRole" style="width: 100%">
            <el-option v-for="role in roleOptions" :key="role" :label="roleLabel(role)" :value="role" />
          </el-select>
        </label>
        <div v-if="addError" class="hint-box danger">{{ addError }}</div>
      </form>
      <template #footer>
        <el-button @click="addVisible = false">取消</el-button>
        <el-button type="primary" :loading="addSaving" @click="submitAddMember">添加</el-button>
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
