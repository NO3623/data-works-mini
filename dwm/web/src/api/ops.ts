import type { OpsActionPayload, OpsActionView, RunbookListView } from '@/types/api'
import { get, post } from '@/utils/http'

function base(teamId: number): string {
  return `/teams/${teamId}/ops`
}

export function listRunbooks(teamId: number): Promise<RunbookListView> {
  return get<RunbookListView>(`${base(teamId)}/runbooks`)
}

/** 危险运维动作仅记录审计留痕（executed=false），需 confirm=true 与 note。 */
export function requestOpsAction(teamId: number, payload: OpsActionPayload): Promise<OpsActionView> {
  return post<OpsActionView>(`${base(teamId)}/actions`, payload)
}
