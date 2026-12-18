import type { ConnectionPayload, ConnectionView } from '@/types/api'
import { del, get, post, put } from '@/utils/http'

function base(teamId: number): string {
  return `/teams/${teamId}/connections`
}

export function listConnections(teamId: number): Promise<ConnectionView[]> {
  return get<ConnectionView[]>(base(teamId))
}

export function getConnection(teamId: number, connectionId: number): Promise<ConnectionView> {
  return get<ConnectionView>(`${base(teamId)}/${connectionId}`)
}

export function createConnection(teamId: number, payload: ConnectionPayload): Promise<ConnectionView> {
  return post<ConnectionView>(base(teamId), payload)
}

export function updateConnection(teamId: number, connectionId: number, payload: ConnectionPayload): Promise<ConnectionView> {
  return put<ConnectionView>(`${base(teamId)}/${connectionId}`, payload)
}

export function deleteConnection(teamId: number, connectionId: number): Promise<null> {
  return del<null>(`${base(teamId)}/${connectionId}`)
}

/** POST /teams/{teamId}/connections/{connectionId}/test，返回是否可达。 */
export function testConnection(teamId: number, connectionId: number): Promise<boolean> {
  return post<boolean>(`${base(teamId)}/${connectionId}/test`, undefined, { timeoutMs: 90000 })
}
