import type { OverviewView, ProbeView } from '@/types/api'
import { get } from '@/utils/http'

/** 团队监控概览（VIEWER 及以上）。 */
export function getTeamOverview(teamId: number): Promise<OverviewView> {
  return get<OverviewView>(`/teams/${teamId}/monitor/overview`)
}

/** 全局监控概览（仅平台 ADMIN，非 ADMIN 返回 403）。 */
export function getGlobalOverview(): Promise<OverviewView> {
  return get<OverviewView>('/monitor/overview')
}

/** 团队连接探活列表。 */
export function listTeamProbes(teamId: number): Promise<ProbeView[]> {
  return get<ProbeView[]>(`/teams/${teamId}/monitor/probes`)
}

/** 全局探活列表（仅平台 ADMIN）。 */
export function listAllProbes(): Promise<ProbeView[]> {
  return get<ProbeView[]>('/monitor/probes')
}
