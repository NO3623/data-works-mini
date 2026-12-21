import type { ColumnInfo, DdlView, SampleView } from '@/types/api'
import { get, post } from '@/utils/http'

function base(teamId: number, connectionId: number): string {
  return `/teams/${teamId}/connections/${connectionId}/catalog`
}

export function listDatabases(teamId: number, connectionId: number): Promise<string[]> {
  return get<string[]>(`${base(teamId, connectionId)}/databases`, { timeoutMs: 30000 })
}

export function listTables(teamId: number, connectionId: number, database: string): Promise<string[]> {
  return get<string[]>(`${base(teamId, connectionId)}/databases/${encodeURIComponent(database)}/tables`)
}

export function listColumns(
  teamId: number,
  connectionId: number,
  database: string,
  table: string,
): Promise<ColumnInfo[]> {
  return get<ColumnInfo[]>(
    `${base(teamId, connectionId)}/databases/${encodeURIComponent(database)}/tables/${encodeURIComponent(table)}/columns`,
  )
}

export function listPartitions(
  teamId: number,
  connectionId: number,
  database: string,
  table: string,
): Promise<string[]> {
  return get<string[]>(
    `${base(teamId, connectionId)}/databases/${encodeURIComponent(database)}/tables/${encodeURIComponent(table)}/partitions`,
  )
}

export function getTableDdl(
  teamId: number,
  connectionId: number,
  database: string,
  table: string,
): Promise<DdlView> {
  return get<DdlView>(
    `${base(teamId, connectionId)}/databases/${encodeURIComponent(database)}/tables/${encodeURIComponent(table)}/ddl`,
  )
}

/** 采样提交（需 TESTER 及以上）：作为 READ 任务进入共享执行队列，返回 taskId，结果通过执行结果接口查看。 */
export function submitSample(
  teamId: number,
  connectionId: number,
  database: string,
  table: string,
  limit?: number,
): Promise<SampleView> {
  const qs = limit ? `?limit=${limit}` : ''
  return post<SampleView>(
    `${base(teamId, connectionId)}/databases/${encodeURIComponent(database)}/tables/${encodeURIComponent(table)}/sample${qs}`,
    limit ? { limit } : undefined,
  )
}
