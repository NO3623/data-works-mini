import type {
  CopyRepositoryPayload,
  CreateScriptPayload,
  HqlScript,
  HqlScriptVersion,
  RefreshResult,
  RepoTableMeta,
  RepoSample,
  Repository,
  RepositoryPayload,
  ScriptDiff,
  UpdateScriptPayload,
} from '@/types/api'
import { del, get, patch, post } from '@/utils/http'

/* -------------------------------- 代码库 -------------------------------- */

function repoBase(teamId: number, projectId: number): string {
  return `/teams/${teamId}/projects/${projectId}/repositories`
}

export function listRepositories(teamId: number, projectId: number): Promise<Repository[]> {
  return get<Repository[]>(repoBase(teamId, projectId))
}

export function getRepository(teamId: number, projectId: number, repositoryId: number): Promise<Repository> {
  return get<Repository>(`${repoBase(teamId, projectId)}/${repositoryId}`)
}

export function createRepository(teamId: number, projectId: number, payload: RepositoryPayload): Promise<Repository> {
  return post<Repository>(repoBase(teamId, projectId), payload)
}

/** 后端使用 PATCH 更新代码库。 */
export function updateRepository(
  teamId: number,
  projectId: number,
  repositoryId: number,
  payload: RepositoryPayload,
): Promise<Repository> {
  return patch<Repository>(`${repoBase(teamId, projectId)}/${repositoryId}`, payload)
}

/** 软删除：非空时返回 409 REPOSITORY_NOT_EMPTY，data 含 scripts/samples/dags 数量。 */
export function deleteRepository(teamId: number, projectId: number, repositoryId: number): Promise<null> {
  return del<null>(`${repoBase(teamId, projectId)}/${repositoryId}`)
}

/** 强制删除（仅 OWNER，物理删除平台记录）；审计已记录。 */
export function forceDeleteRepository(teamId: number, projectId: number, repositoryId: number): Promise<null> {
  return del<null>(`${repoBase(teamId, projectId)}/${repositoryId}/force`)
}

export function restoreRepository(teamId: number, projectId: number, repositoryId: number): Promise<null> {
  return post<null>(`${repoBase(teamId, projectId)}/${repositoryId}/restore`)
}

/** 复制代码库到同团队的目标项目。后端路径为 /teams/{teamId}/repositories/{repositoryId}/copy。 */
export function copyRepository(teamId: number, repositoryId: number, payload: CopyRepositoryPayload): Promise<Repository> {
  return post<Repository>(`/teams/${teamId}/repositories/${repositoryId}/copy`, payload)
}

/* ------------------------------- HQL 脚本 ------------------------------- */

function scriptBase(teamId: number, projectId: number, repositoryId: number): string {
  return `${repoBase(teamId, projectId)}/${repositoryId}/scripts`
}

export function listScripts(teamId: number, projectId: number, repositoryId: number): Promise<HqlScript[]> {
  return get<HqlScript[]>(scriptBase(teamId, projectId, repositoryId))
}

export function getScript(teamId: number, projectId: number, repositoryId: number, scriptId: number): Promise<HqlScript> {
  return get<HqlScript>(`${scriptBase(teamId, projectId, repositoryId)}/${scriptId}`)
}

export function createScript(
  teamId: number,
  projectId: number,
  repositoryId: number,
  payload: CreateScriptPayload,
): Promise<HqlScript> {
  return post<HqlScript>(scriptBase(teamId, projectId, repositoryId), payload)
}

export function updateScript(
  teamId: number,
  projectId: number,
  repositoryId: number,
  scriptId: number,
  payload: UpdateScriptPayload,
): Promise<HqlScript> {
  return patch<HqlScript>(`${scriptBase(teamId, projectId, repositoryId)}/${scriptId}`, payload)
}

export function saveScriptVersion(
  teamId: number,
  projectId: number,
  repositoryId: number,
  scriptId: number,
  content: string,
): Promise<HqlScriptVersion> {
  return post<HqlScriptVersion>(`${scriptBase(teamId, projectId, repositoryId)}/${scriptId}/versions`, { content })
}

export function getScriptVersion(
  teamId: number,
  projectId: number,
  repositoryId: number,
  scriptId: number,
  versionNo: number,
): Promise<HqlScriptVersion> {
  return get<HqlScriptVersion>(`${scriptBase(teamId, projectId, repositoryId)}/${scriptId}/versions/${versionNo}`)
}

export function diffScriptVersions(
  teamId: number,
  projectId: number,
  repositoryId: number,
  scriptId: number,
  from: number,
  to: number,
): Promise<ScriptDiff> {
  return get<ScriptDiff>(`${scriptBase(teamId, projectId, repositoryId)}/${scriptId}/diff?from=${from}&to=${to}`)
}

export function rollbackScript(
  teamId: number,
  projectId: number,
  repositoryId: number,
  scriptId: number,
  versionNo: number,
): Promise<HqlScriptVersion> {
  return post<HqlScriptVersion>(`${scriptBase(teamId, projectId, repositoryId)}/${scriptId}/rollback`, { versionNo })
}

/* --------------------------- 代码库表元数据 / 样例 --------------------------- */

function metaBase(teamId: number, projectId: number, repositoryId: number): string {
  return `${repoBase(teamId, projectId)}/${repositoryId}/table-meta`
}

export function listTableMeta(teamId: number, projectId: number, repositoryId: number): Promise<RepoTableMeta[]> {
  return get<RepoTableMeta[]>(metaBase(teamId, projectId, repositoryId))
}

export function refreshTableMeta(
  teamId: number,
  projectId: number,
  repositoryId: number,
  metaId: number,
): Promise<RefreshResult> {
  return post<RefreshResult>(`${metaBase(teamId, projectId, repositoryId)}/${metaId}/refresh`)
}

function sampleBase(teamId: number, projectId: number, repositoryId: number): string {
  return `${repoBase(teamId, projectId)}/${repositoryId}/samples`
}

export function listRepoSamples(teamId: number, projectId: number, repositoryId: number): Promise<RepoSample[]> {
  return get<RepoSample[]>(sampleBase(teamId, projectId, repositoryId))
}

export function refreshRepoSample(
  teamId: number,
  projectId: number,
  repositoryId: number,
  sampleId: number,
): Promise<RefreshResult> {
  return post<RefreshResult>(`${sampleBase(teamId, projectId, repositoryId)}/${sampleId}/refresh`)
}
