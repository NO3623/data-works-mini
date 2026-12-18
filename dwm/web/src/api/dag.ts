import type {
  DagRunView,
  DagView,
  GraphView,
  PatchDagPayload,
  RerunPayload,
  RunDetailView,
  SaveDagPayload,
  TimelineView,
} from '@/types/api'
import { del, get, patch, post, put } from '@/utils/http'

/* ------------------------------ DAG 定义 ------------------------------ */

function dagBase(teamId: number, projectId: number, repositoryId: number): string {
  return `/teams/${teamId}/projects/${projectId}/repositories/${repositoryId}/dags`
}

export function listDags(teamId: number, projectId: number, repositoryId: number): Promise<DagView[]> {
  return get<DagView[]>(dagBase(teamId, projectId, repositoryId))
}

export function getDag(teamId: number, projectId: number, repositoryId: number, dagId: number): Promise<DagView> {
  return get<DagView>(`${dagBase(teamId, projectId, repositoryId)}/${dagId}`)
}

export function createDag(teamId: number, projectId: number, repositoryId: number, payload: SaveDagPayload): Promise<DagView> {
  return post<DagView>(dagBase(teamId, projectId, repositoryId), payload)
}

/** 后端 PUT 更新会重建节点/边并递增版本，重跑时旧运行仍按快照执行。 */
export function updateDag(
  teamId: number,
  projectId: number,
  repositoryId: number,
  dagId: number,
  payload: SaveDagPayload,
): Promise<DagView> {
  return put<DagView>(`${dagBase(teamId, projectId, repositoryId)}/${dagId}`, payload)
}

/** PATCH 仅更新元数据（名称/启停/失败策略/超时/并行度）。 */
export function patchDag(
  teamId: number,
  projectId: number,
  repositoryId: number,
  dagId: number,
  payload: PatchDagPayload,
): Promise<DagView> {
  return patch<DagView>(`${dagBase(teamId, projectId, repositoryId)}/${dagId}`, payload)
}

export function deleteDag(teamId: number, projectId: number, repositoryId: number, dagId: number): Promise<null> {
  return del<null>(`${dagBase(teamId, projectId, repositoryId)}/${dagId}`)
}

/* ------------------------------ DAG 运行 ------------------------------ */

export function triggerDagRun(
  teamId: number,
  dagId: number,
  params?: Record<string, unknown>,
): Promise<DagRunView> {
  return post<DagRunView>(`/teams/${teamId}/dags/${dagId}/runs`, { dagId, params: params ?? {} })
}

export interface RunListQuery {
  dagId?: number | null
  repositoryId?: number | null
  status?: string | null
}

export function listDagRuns(teamId: number, query: RunListQuery = {}): Promise<DagRunView[]> {
  const parts: string[] = []
  if (query.dagId) parts.push(`dagId=${query.dagId}`)
  if (query.repositoryId) parts.push(`repositoryId=${query.repositoryId}`)
  if (query.status) parts.push(`status=${encodeURIComponent(query.status)}`)
  const qs = parts.length ? `?${parts.join('&')}` : ''
  return get<DagRunView[]>(`/teams/${teamId}/dag-runs${qs}`)
}

export function getDagRun(teamId: number, runId: number): Promise<RunDetailView> {
  return get<RunDetailView>(`/teams/${teamId}/dag-runs/${runId}`)
}

export function getDagRunGraph(teamId: number, runId: number): Promise<GraphView> {
  return get<GraphView>(`/teams/${teamId}/dag-runs/${runId}/graph`)
}

export function getDagRunTimeline(teamId: number, runId: number): Promise<TimelineView> {
  return get<TimelineView>(`/teams/${teamId}/dag-runs/${runId}/timeline`)
}

export function rerunDag(teamId: number, runId: number, payload: RerunPayload): Promise<DagRunView> {
  return post<DagRunView>(`/teams/${teamId}/dag-runs/${runId}/rerun`, payload)
}

export function cancelDagRun(teamId: number, runId: number): Promise<DagRunView> {
  return post<DagRunView>(`/teams/${teamId}/dag-runs/${runId}/cancel`)
}

export function retryDagNode(teamId: number, runId: number, nodeId: number): Promise<DagRunView> {
  return post<DagRunView>(`/teams/${teamId}/dag-runs/${runId}/nodes/${nodeId}/retry`)
}

export function skipDagNode(teamId: number, runId: number, nodeId: number): Promise<DagRunView> {
  return post<DagRunView>(`/teams/${teamId}/dag-runs/${runId}/nodes/${nodeId}/skip`)
}

export function cancelDagNode(teamId: number, runId: number, nodeId: number): Promise<DagRunView> {
  return post<DagRunView>(`/teams/${teamId}/dag-runs/${runId}/nodes/${nodeId}/cancel`)
}
