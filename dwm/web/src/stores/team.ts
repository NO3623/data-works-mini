import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import type { CreateTeamPayload, Team, TeamMember, TeamRole, UpdateTeamPayload } from '@/types/api'
import * as teamApi from '@/api/teams'
import { roleRank } from '@/utils/labels'
import { useUserStore } from '@/stores/user'

const STORAGE_KEY = 'dwm.currentTeamId'

function readStoredTeamId(): number | null {
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY)
    if (!raw) return null
    const parsed = Number(raw)
    return Number.isFinite(parsed) && parsed > 0 ? parsed : null
  } catch {
    return null
  }
}

function storeTeamId(teamId: number | null): void {
  try {
    if (teamId === null) window.localStorage.removeItem(STORAGE_KEY)
    else window.localStorage.setItem(STORAGE_KEY, String(teamId))
  } catch {
    // localStorage 不可用时仅保留内存状态
  }
}

export const useTeamStore = defineStore('team', () => {
  const userStore = useUserStore()

  const teams = ref<Team[]>([])
  const currentTeamId = ref<number | null>(readStoredTeamId())
  const currentTeam = ref<Team | null>(null)
  const members = ref<TeamMember[]>([])
  /** 非 ADMIN 用户在成员表中的真实团队角色；平台 ADMIN 恒视同团队管理员（ADMIN）。 */
  const memberRole = ref<TeamRole | null>(null)
  const loading = ref(false)
  const teamsLoaded = ref(false)
  let loadingPromise: Promise<void> | null = null

  const isAdmin = computed(() => userStore.isAdmin)

  /** 当前团队的有效角色：平台 ADMIN 视同团队管理员（ADMIN），否则取成员表中的角色。 */
  const currentRole = computed<TeamRole | null>(() => {
    if (isAdmin.value) return 'ADMIN'
    return memberRole.value
  })

  const currentTeamName = computed(() => currentTeam.value?.name ?? '未选择团队')

  function can(required: TeamRole): boolean {
    const role = currentRole.value
    if (!role) return false
    return roleRank(role) >= roleRank(required)
  }

  function persistTeamId(teamId: number | null): void {
    currentTeamId.value = teamId
    storeTeamId(teamId)
  }

  function clearCurrent(): void {
    currentTeam.value = null
    members.value = []
    memberRole.value = null
  }

  function deriveMemberRole(list: TeamMember[]): void {
    const userId = userStore.userId
    if (userId === null || isAdmin.value) {
      memberRole.value = null
      return
    }
    const mine = list.find((member) => member.userId === userId)
    memberRole.value = mine ? mine.teamRole : null
  }

  async function loadTeams(): Promise<Team[]> {
    loading.value = true
    try {
      const list = await teamApi.listTeams()
      teams.value = list
      teamsLoaded.value = true
      if (currentTeamId.value !== null && !list.some((team) => team.id === currentTeamId.value)) {
        // 当前团队已不存在或不再可访问
        persistTeamId(null)
        clearCurrent()
      }
      return list
    } finally {
      loading.value = false
    }
  }

  /** 拉取当前团队详情与成员列表，并据此计算当前用户角色。 */
  async function refreshCurrent(): Promise<void> {
    const teamId = currentTeamId.value
    if (teamId === null) {
      clearCurrent()
      return
    }
    const [team, memberList] = await Promise.all([teamApi.getTeam(teamId), teamApi.listMembers(teamId)])
    if (currentTeamId.value !== teamId) return
    currentTeam.value = team
    members.value = memberList
    deriveMemberRole(memberList)
  }

  async function ensureCurrentLoaded(): Promise<void> {
    if (currentTeamId.value === null) {
      clearCurrent()
      return
    }
    if (currentTeam.value && currentTeam.value.id === currentTeamId.value) return
    if (!loadingPromise) {
      loadingPromise = (async () => {
        try {
          await refreshCurrent()
        } catch (error) {
          clearCurrent()
          throw error
        } finally {
          loadingPromise = null
        }
      })()
    }
    await loadingPromise
  }

  async function selectTeam(teamId: number): Promise<void> {
    persistTeamId(teamId)
    clearCurrent()
    try {
      await refreshCurrent()
    } catch (error) {
      persistTeamId(null)
      clearCurrent()
      throw error
    }
  }

  async function createTeam(payload: CreateTeamPayload): Promise<Team> {
    const team = await teamApi.createTeam(payload)
    await loadTeams()
    await selectTeam(team.id)
    return team
  }

  async function updateCurrent(payload: UpdateTeamPayload): Promise<Team> {
    const teamId = requireTeamId()
    const team = await teamApi.updateTeam(teamId, payload)
    replaceTeam(team)
    if (currentTeamId.value === team.id) currentTeam.value = team
    return team
  }

  async function setPaused(paused: boolean): Promise<Team> {
    const teamId = requireTeamId()
    const team = await teamApi.setTeamPaused(teamId, paused)
    replaceTeam(team)
    if (currentTeamId.value === team.id) currentTeam.value = team
    return team
  }

  async function addMember(nickname: string, role: TeamRole): Promise<TeamMember> {
    const teamId = requireTeamId()
    const member = await teamApi.addMember(teamId, nickname, role)
    await refreshMembers()
    return member
  }

  async function changeMemberRole(userId: number, role: TeamRole): Promise<void> {
    const teamId = requireTeamId()
    await teamApi.changeMemberRole(teamId, userId, role)
    await refreshMembers()
  }

  async function removeMember(userId: number): Promise<void> {
    const teamId = requireTeamId()
    await teamApi.removeMember(teamId, userId)
    await refreshMembers()
  }

  async function refreshMembers(): Promise<void> {
    const teamId = currentTeamId.value
    if (teamId === null) return
    const list = await teamApi.listMembers(teamId)
    if (currentTeamId.value !== teamId) return
    members.value = list
    deriveMemberRole(list)
  }

  function replaceTeam(team: Team): void {
    const index = teams.value.findIndex((item) => item.id === team.id)
    if (index >= 0) teams.value.splice(index, 1, team)
    else teams.value.push(team)
  }

  function requireTeamId(): number {
    if (currentTeamId.value === null) throw new Error('尚未选择团队')
    return currentTeamId.value
  }

  function reset(): void {
    teams.value = []
    teamsLoaded.value = false
    persistTeamId(null)
    clearCurrent()
  }

  return {
    teams,
    currentTeamId,
    currentTeam,
    members,
    memberRole,
    currentRole,
    isAdmin,
    loading,
    teamsLoaded,
    currentTeamName,
    can,
    loadTeams,
    refreshCurrent,
    ensureCurrentLoaded,
    selectTeam,
    createTeam,
    updateCurrent,
    setPaused,
    addMember,
    changeMemberRole,
    removeMember,
    refreshMembers,
    reset,
  }
})
