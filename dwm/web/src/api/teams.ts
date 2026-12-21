import type {
  CreateTeamPayload,
  Team,
  TeamMember,
  TeamRole,
  UpdateTeamPayload,
} from '@/types/api'
import { del, get, patch, post, put } from '@/utils/http'

export function listTeams(): Promise<Team[]> {
  return get<Team[]>('/teams')
}

export function createTeam(payload: CreateTeamPayload): Promise<Team> {
  return post<Team>('/teams', payload)
}

export function getTeam(teamId: number): Promise<Team> {
  return get<Team>(`/teams/${teamId}`)
}

export function updateTeam(teamId: number, payload: UpdateTeamPayload): Promise<Team> {
  return put<Team>(`/teams/${teamId}`, payload)
}

/** PATCH /teams/{teamId}/pause，请求体 { paused }。 */
export function setTeamPaused(teamId: number, paused: boolean): Promise<Team> {
  return patch<Team>(`/teams/${teamId}/pause`, { paused })
}

export function deleteTeam(teamId: number): Promise<null> {
  return del<null>(`/teams/${teamId}`)
}

export function listMembers(teamId: number): Promise<TeamMember[]> {
  return get<TeamMember[]>(`/teams/${teamId}/members`)
}

/** 按用户昵称添加成员（未设置昵称的历史用户由后端回退按用户名匹配）。 */
export function addMember(teamId: number, nickname: string, teamRole: TeamRole): Promise<TeamMember> {
  return post<TeamMember>(`/teams/${teamId}/members`, { nickname, teamRole })
}

export function removeMember(teamId: number, userId: number): Promise<null> {
  return del<null>(`/teams/${teamId}/members/${userId}`)
}

export function changeMemberRole(teamId: number, userId: number, teamRole: TeamRole): Promise<null> {
  return patch<null>(`/teams/${teamId}/members/${userId}/role`, { teamRole })
}
