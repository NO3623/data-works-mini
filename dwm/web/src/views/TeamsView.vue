<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { Team } from '@/types/api'
import { useTeamStore } from '@/stores/team'
import { useUserStore } from '@/stores/user'
import { describeError } from '@/utils/http'

const route = useRoute()
const router = useRouter()
const teamStore = useTeamStore()
const userStore = useUserStore()

const loading = ref(false)
const errorText = ref('')
const switchingId = ref<number | null>(null)
const createVisible = ref(false)
const creating = ref(false)
const createError = ref('')
const createForm = reactive({ code: '', name: '', description: '' })

const needTeam = computed(() => route.query.needTeam === '1' || teamStore.currentTeamId === null)
const teams = computed(() => teamStore.teams)
const currentTeamId = computed(() => teamStore.currentTeamId)

onMounted(async () => {
  await reload()
})

async function reload(): Promise<void> {
  loading.value = true
  errorText.value = ''
  try {
    await teamStore.loadTeams()
    if (teamStore.currentTeamId !== null && !teamStore.currentTeam) {
      await teamStore.refreshCurrent().catch(() => undefined)
    }
  } catch (error) {
    errorText.value = describeError(error)
  } finally {
    loading.value = false
  }
}

async function switchTo(team: Team, target: '/projects' | '/team' = '/projects'): Promise<void> {
  switchingId.value = team.id
  try {
    await teamStore.selectTeam(team.id)
    ElMessage.success(`已选择团队：${team.name}`)
    const redirect = typeof route.query.redirect === 'string' && route.query.redirect.startsWith('/') ? route.query.redirect : ''
    if (redirect) await router.push(redirect)
    else await router.push(target)
  } catch (error) {
    ElMessage.error(describeError(error))
  } finally {
    switchingId.value = null
  }
}

function openCreate(): void {
  createForm.code = ''
  createForm.name = ''
  createForm.description = ''
  createError.value = ''
  createVisible.value = true
}

async function submitCreate(): Promise<void> {
  createError.value = ''
  const code = createForm.code.trim()
  const name = createForm.name.trim()
  if (!/^[a-z][a-z0-9_]{1,20}$/.test(code)) {
    createError.value = '团队 code 需以小写字母开头，仅含小写字母、数字、下划线，长度 2–21'
    return
  }
  if (!name) {
    createError.value = '请填写团队名称'
    return
  }
  creating.value = true
  try {
    const team = await teamStore.createTeam({
      code,
      name,
      description: createForm.description.trim() || undefined,
    })
    createVisible.value = false
    ElMessage.success(`团队「${team.name}」创建成功，你已成为团队所有者`)
    await router.push('/team')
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
      <div>
        <h1 class="page-title">我的团队</h1>
        <p class="page-subtitle">
          你可以在多个团队之间切换；平台不设默认团队，所有团队资源请求都基于当前团队。
          <template v-if="userStore.isAdmin">平台 ADMIN 可查看全部团队并视同拥有全部角色。</template>
        </p>
      </div>
      <div class="page-actions">
        <el-button :loading="loading" @click="reload">刷新</el-button>
        <el-button type="primary" @click="openCreate">创建团队</el-button>
      </div>
    </div>

    <div v-if="needTeam" class="hint-box info">
      尚未选择当前团队：请在下方列表中选择一个团队（点击「切换为当前团队」），或创建一个新团队开始使用。
    </div>

    <div v-if="errorText" class="hint-box danger">
      {{ errorText }}
      <el-button link type="primary" @click="reload">重试</el-button>
    </div>

    <div v-loading="loading" class="panel" style="min-height: 180px">
      <div v-if="!loading && teams.length === 0" class="empty-wrap">
        <el-empty description="你还没有加入任何团队">
          <el-button type="primary" @click="openCreate">创建第一个团队</el-button>
        </el-empty>
      </div>

      <div v-else class="card-grid">
        <div v-for="team in teams" :key="team.id" class="team-card" :class="{ current: team.id === currentTeamId }">
          <div class="team-card-head">
            <div class="team-name">
              {{ team.name }}
              <span v-if="team.id === currentTeamId" class="current-badge">当前团队</span>
            </div>
            <div class="team-code mono">{{ team.code }}</div>
          </div>
          <div class="team-desc">{{ team.description || '暂无描述' }}</div>
          <div class="team-meta">
            <span>团队 ID：{{ team.id }}</span>
            <span v-if="team.createdBy">创建人 ID：{{ team.createdBy }}</span>
          </div>
          <div class="team-tags">
            <el-tag v-if="team.paused" type="warning" size="small" effect="dark">已暂停（排队任务不会派发）</el-tag>
            <el-tag v-else type="success" size="small" effect="plain">运行中</el-tag>
          </div>
          <div class="team-actions">
            <el-button
              type="primary"
              size="small"
              :disabled="team.id === currentTeamId"
              :loading="switchingId === team.id"
              @click="switchTo(team, '/projects')"
            >
              {{ team.id === currentTeamId ? '已选中' : '切换为当前团队' }}
            </el-button>
            <el-button size="small" :loading="switchingId === team.id" @click="switchTo(team, '/team')">
              团队设置
            </el-button>
          </div>
        </div>
      </div>
    </div>

    <div class="panel">
      <div class="panel-title">团队说明</div>
      <div class="tips">
        <div>· 新建团队后，创建者自动成为团队所有者（OWNER）。所有者可按用户 ID 添加成员并分配 OWNER / DEVELOPER / VIEWER 角色。</div>
        <div>· 非团队成员访问团队资源会返回 404（不暴露资源是否存在）；成员角色不足会返回 403。</div>
        <div>· 团队暂停后，该团队排队中的任务不会派发，等待原因显示为「团队已暂停」；恢复后自动继续。</div>
        <div>· 团队执行策略（如并发上限）暂未提供配置接口，由平台配置统一管理，本页不提供该项设置。</div>
      </div>
    </div>

    <el-dialog v-model="createVisible" title="创建团队" width="480px" :close-on-click-modal="false">
      <form class="dialog-form" @submit.prevent="submitCreate">
        <label class="field">
          <span>团队 code <em>*</em></span>
          <el-input v-model="createForm.code" placeholder="小写字母开头，如 sales_bi" maxlength="21" show-word-limit />
          <span class="field-tip">用于团队库前缀（如 teamcode_dbname），创建后不可修改</span>
        </label>
        <label class="field">
          <span>团队名称 <em>*</em></span>
          <el-input v-model="createForm.name" placeholder="例如：销售 BI 团队" maxlength="128" />
        </label>
        <label class="field">
          <span>描述</span>
          <el-input v-model="createForm.description" type="textarea" :rows="3" placeholder="可选" />
        </label>
        <div v-if="createError" class="hint-box danger">{{ createError }}</div>
      </form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">创建并进入</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.empty-wrap {
  padding: 20px 0;
}

.team-card {
  border: 1px solid var(--dwm-border);
  border-radius: 10px;
  padding: 14px 16px;
  background: #fff;
  display: flex;
  flex-direction: column;
  gap: 8px;
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}

.team-card:hover {
  border-color: #bfd5ff;
  box-shadow: 0 4px 14px rgba(37, 99, 235, 0.08);
}

.team-card.current {
  border-color: #2563eb;
  background: linear-gradient(180deg, #f5f9ff, #ffffff);
}

.team-card-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: 8px;
}

.team-name {
  font-size: 15px;
  font-weight: 700;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.current-badge {
  font-size: 11px;
  font-weight: 600;
  color: #1d4ed8;
  background: #e8f1ff;
  border-radius: 999px;
  padding: 1px 8px;
}

.team-code {
  color: var(--dwm-text-secondary);
  background: #f1f5f9;
  border-radius: 4px;
  padding: 1px 6px;
}

.team-desc {
  font-size: 13px;
  color: var(--dwm-text-secondary);
  min-height: 20px;
}

.team-meta {
  display: flex;
  gap: 12px;
  font-size: 12px;
  color: var(--dwm-text-muted);
}

.team-tags {
  min-height: 22px;
}

.team-actions {
  display: flex;
  gap: 8px;
  margin-top: 2px;
}

.tips {
  font-size: 13px;
  color: var(--dwm-text-secondary);
  line-height: 1.9;
}

.dialog-form {
  display: flex;
  flex-direction: column;
  gap: 14px;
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
