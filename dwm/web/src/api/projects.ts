import type {
  CreateDesignDocPayload,
  CreateProjectPayload,
  CreateRequirementPayload,
  DesignDoc,
  DesignDocVersion,
  Project,
  Requirement,
  UpdateProjectPayload,
  UpdateRequirementPayload,
} from '@/types/api'
import { del, get, patch, post } from '@/utils/http'

/* --------------------------------- 项目 --------------------------------- */

function projectBase(teamId: number): string {
  return `/teams/${teamId}/projects`
}

export function listProjects(teamId: number): Promise<Project[]> {
  return get<Project[]>(projectBase(teamId))
}

export function getProject(teamId: number, projectId: number): Promise<Project> {
  return get<Project>(`${projectBase(teamId)}/${projectId}`)
}

export function createProject(teamId: number, payload: CreateProjectPayload): Promise<Project> {
  return post<Project>(projectBase(teamId), payload)
}

/** 后端使用 PATCH 更新项目。 */
export function updateProject(teamId: number, projectId: number, payload: UpdateProjectPayload): Promise<Project> {
  return patch<Project>(`${projectBase(teamId)}/${projectId}`, payload)
}

export function deleteProject(teamId: number, projectId: number): Promise<null> {
  return del<null>(`${projectBase(teamId)}/${projectId}`)
}

/* --------------------------------- 需求 --------------------------------- */

function requirementBase(teamId: number, projectId: number): string {
  return `${projectBase(teamId)}/${projectId}/requirements`
}

export function listRequirements(teamId: number, projectId: number): Promise<Requirement[]> {
  return get<Requirement[]>(requirementBase(teamId, projectId))
}

export function createRequirement(teamId: number, projectId: number, payload: CreateRequirementPayload): Promise<Requirement> {
  return post<Requirement>(requirementBase(teamId, projectId), payload)
}

export function updateRequirement(
  teamId: number,
  projectId: number,
  requirementId: number,
  payload: UpdateRequirementPayload,
): Promise<Requirement> {
  return patch<Requirement>(`${requirementBase(teamId, projectId)}/${requirementId}`, payload)
}

export function deleteRequirement(teamId: number, projectId: number, requirementId: number): Promise<null> {
  return del<null>(`${requirementBase(teamId, projectId)}/${requirementId}`)
}

/* ------------------------------- 设计文档 ------------------------------- */

function designDocBase(teamId: number, projectId: number): string {
  return `${projectBase(teamId)}/${projectId}/design-docs`
}

export function listDesignDocs(teamId: number, projectId: number): Promise<DesignDoc[]> {
  return get<DesignDoc[]>(designDocBase(teamId, projectId))
}

export function getDesignDoc(teamId: number, projectId: number, docId: number): Promise<DesignDoc> {
  return get<DesignDoc>(`${designDocBase(teamId, projectId)}/${docId}`)
}

export function createDesignDoc(teamId: number, projectId: number, payload: CreateDesignDocPayload): Promise<DesignDoc> {
  return post<DesignDoc>(designDocBase(teamId, projectId), payload)
}

export function saveDesignDocVersion(
  teamId: number,
  projectId: number,
  docId: number,
  content: string,
): Promise<DesignDocVersion> {
  return post<DesignDocVersion>(`${designDocBase(teamId, projectId)}/${docId}/versions`, { content })
}

export function getDesignDocVersion(
  teamId: number,
  projectId: number,
  docId: number,
  versionNo: number,
): Promise<DesignDocVersion> {
  return get<DesignDocVersion>(`${designDocBase(teamId, projectId)}/${docId}/versions/${versionNo}`)
}

export function rollbackDesignDoc(
  teamId: number,
  projectId: number,
  docId: number,
  versionNo: number,
): Promise<DesignDocVersion> {
  return post<DesignDocVersion>(`${designDocBase(teamId, projectId)}/${docId}/rollback`, { versionNo })
}
