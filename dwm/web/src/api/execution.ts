import type { QueueView, ResultView, SubmitExecutionPayload, TaskView } from '@/types/api'
import { get, post } from '@/utils/http'

/** 提交执行（短路径 /teams/{teamId}/repositories/{repositoryId}/executions）。 */
export function submitExecution(
  teamId: number,
  repositoryId: number,
  payload: SubmitExecutionPayload,
): Promise<TaskView> {
  return post<TaskView>(`/teams/${teamId}/repositories/${repositoryId}/executions`, payload)
}

export function listExecutions(teamId: number, status?: string): Promise<TaskView[]> {
  const query = status ? `?status=${encodeURIComponent(status)}` : ''
  return get<TaskView[]>(`/teams/${teamId}/executions${query}`)
}

export function getExecution(teamId: number, taskId: number): Promise<TaskView> {
  return get<TaskView>(`/teams/${teamId}/executions/${taskId}`)
}

export function getExecutionResult(teamId: number, taskId: number): Promise<ResultView> {
  return get<ResultView>(`/teams/${teamId}/executions/${taskId}/result`)
}

export function cancelExecution(teamId: number, taskId: number): Promise<TaskView> {
  return post<TaskView>(`/teams/${teamId}/executions/${taskId}/cancel`)
}

/** 团队队列快照（GET /teams/{teamId}/monitor/queue）。 */
export function getTeamQueue(teamId: number): Promise<QueueView> {
  return get<QueueView>(`/teams/${teamId}/monitor/queue`)
}
