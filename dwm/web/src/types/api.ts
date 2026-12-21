/** 后端统一响应包络：{ code, message, data, traceId }。成功 code 为 "OK"（ErrorCode.OK.name()）。 */
export interface ApiEnvelope<T> {
  code: string
  message: string
  data: T
  traceId?: string
}

export interface CsrfInfo {
  headerName: string
  parameterName: string
  token: string
}

export interface Principal {
  userId: number
  username: string
  globalRole: string
  authSource: string
}

export interface AuthResponse {
  principal: Principal
  mustChangePassword: boolean
}

export interface LoginPayload {
  username: string
  password: string
}

export interface RegisterPayload {
  username: string
  password: string
  displayName?: string
}

export interface ChangePasswordPayload {
  oldPassword: string
  newPassword: string
}

/* ------------------------------- 团队 ------------------------------- */

export type TeamRole = 'ADMIN' | 'DEVELOPER' | 'TESTER' | 'VIEWER'

export interface Team {
  id: number
  code: string
  name: string
  description: string | null
  paused: boolean
  createdBy?: number | null
}

export interface TeamMember {
  id: number
  teamId: number
  userId: number
  teamRole: TeamRole
  username?: string | null
  nickname?: string | null
}

export interface CreateTeamPayload {
  code: string
  name: string
  description?: string
}

export interface UpdateTeamPayload {
  name: string
  description?: string
}

/* ------------------------------- 连接 ------------------------------- */

export interface ConnectionView {
  id: number
  name: string
  username: string | null
  jdbcUrl: string
  clusterRef: string
  enabled: boolean
  keyVersion: number
  passwordSet: boolean
  maxConcurrency: number
  extraParams: Record<string, unknown> | null
}

export interface ConnectionPayload {
  name: string
  jdbcUrl: string
  username?: string | null
  password?: string | null
  extraParams?: Record<string, unknown> | null
  enabled?: boolean
  maxConcurrency?: number | null
}

/* --------------------------- 项目 / 需求 / 设计 --------------------------- */

export interface Project {
  id: number
  teamId: number
  code: string
  name: string
  description: string | null
  ownerId?: number | null
}

export interface CreateProjectPayload {
  code: string
  name: string
  description?: string
}

export interface UpdateProjectPayload {
  name: string
  description?: string
}

export interface Requirement {
  id: number
  projectId: number
  code: string
  title: string
  description: string | null
  status: string
  ownerId?: number | null
}

export interface CreateRequirementPayload {
  code: string
  title: string
  description?: string
  status?: string
  ownerId?: number | null
}

export interface UpdateRequirementPayload {
  title?: string
  description?: string
  status?: string
}

export interface DesignDoc {
  id: number
  projectId: number
  requirementId: number | null
  title: string
  docType: string | null
  status: string
  ownerId?: number | null
  latestVersionNo: number
}

export interface DesignDocVersion {
  id: number
  designDocId: number
  versionNo: number
  content: string
  contentFormat: string
  createdBy?: number | null
}

export interface CreateDesignDocPayload {
  requirementId?: number | null
  title: string
  docType?: string
  status?: string
  content: string
}

/* ------------------------- 代码库 / 脚本 / 元数据 ------------------------- */

export interface Repository {
  id: number
  projectId: number
  name: string
  description: string | null
  defaultConnectionId: number | null
  layout: string | null
  deletedAt: string | null
}

export interface RepositoryPayload {
  name: string
  description?: string
  defaultConnectionId?: number | null
  layout?: Record<string, unknown> | null
}

export interface CopyRepositoryPayload {
  targetProjectId: number
  name?: string
}

export interface HqlScript {
  id: number
  repositoryId: number
  name: string
  description: string | null
  defaultDb: string | null
  timeoutSec: number
  currentVersion: number
  enabled: boolean
}

export interface CreateScriptPayload {
  name: string
  description?: string
  defaultDb?: string
  timeoutSec?: number | null
  enabled?: boolean
  content: string
}

export interface UpdateScriptPayload {
  name?: string
  description?: string
  defaultDb?: string
  timeoutSec?: number | null
  enabled?: boolean
}

export interface HqlScriptVersion {
  id: number
  scriptId: number
  versionNo: number
  content: string
  createdBy?: number | null
}

export interface ScriptDiffLine {
  line: number
  from: string | null
  to: string | null
  changed: boolean
}

export interface ScriptDiff {
  fromVersion: number
  toVersion: number
  lines: ScriptDiffLine[]
}

export interface RepoSample {
  id: number
  repositoryId: number
  connectionId: number | null
  dbName: string
  tableName: string
  sample: string
  rowCount: number
  truncated: boolean
}

export interface RepoTableMeta {
  id: number
  repositoryId: number
  connectionId: number | null
  dbName: string
  tableName: string
  columns: string
  ddl: string | null
  partitions: string
}

export interface RefreshResult {
  supported: boolean
  message: string
}

/* ------------------------------- 执行 ------------------------------- */

export type TaskStatus =
  | 'QUEUED'
  | 'WAITING'
  | 'RUNNING'
  | 'SUCCESS'
  | 'FAILED'
  | 'TIMEOUT'
  | 'CANCELLED'
  | 'INTERRUPTED'
  | string

export interface TaskView {
  id: number
  teamId: number
  repositoryId: number | null
  connectionId: number | null
  taskType: 'READ' | 'WRITE' | string
  status: TaskStatus
  queueSeq: number | null
  attempt: number
  nextAttemptAt: string | null
  waitReason: string | null
  waitSince: string | null
  lockKeys: string[] | null
  dagRunId: number | null
  dagNodeId: number | null
  startedAt: string | null
  finishedAt: string | null
  errorCode: string | null
  errorMessage: string | null
  sourceKey: string | null
  parserMode: string | null
  parserNote: string | null
  createdAt: string | null
}

export interface ResultView {
  taskId: number
  columns: string[] | null
  rows: Record<string, unknown>[] | null
  rowCount: number
  truncated: boolean
  previewTruncated: boolean
  rowLimit: number
  byteLimit: number
}

export interface QueueView {
  queued: number
  running: number
  byStatus: Record<string, number>
  waitReasons: Record<string, number>
  queuedByTeam: Record<string, number>
}

export interface SubmitExecutionPayload {
  sqlText?: string
  scriptId?: number | null
  scriptVersion?: number | null
  defaultDb?: string
  connectionId?: number | null
  params?: Record<string, unknown> | null
  confirm?: boolean
  sourceKey?: string
}

/* -------------------------------- DAG -------------------------------- */

export type FailurePolicy = 'STOP_ON_FAILURE' | 'CONTINUE_ON_FAILURE' | 'PAUSE_ON_FAILURE' | string

export interface DagNodeView {
  id: number
  name: string
  nodeType: string
  scriptId: number | null
  scriptVersion: number | null
  sqlText: string | null
  params: Record<string, unknown> | null
  priority: number
  topoSeq: number
  orderIndex: number
  connectionId: number | null
}

export interface DagEdgeView {
  id: number | null
  fromNodeId: number
  toNodeId: number
  from: string | null
  to: string | null
}

export interface DagView {
  id: number
  teamId: number
  repositoryId: number
  name: string
  version: number
  enabled: boolean
  failurePolicy: FailurePolicy
  timeoutSec: number | null
  maxParallel: number
  deletedAt: string | null
  createdAt: string | null
  updatedAt: string | null
  nodes: DagNodeView[]
  edges: DagEdgeView[]
}

export interface SaveDagNode {
  name: string
  nodeType?: string
  scriptId?: number | null
  scriptVersion?: number | null
  sqlText?: string | null
  params?: Record<string, unknown> | null
  priority?: number | null
  connectionId?: number | null
}

export interface SaveDagEdge {
  from: string
  to: string
}

export interface SaveDagPayload {
  name: string
  failurePolicy?: string
  timeoutSec?: number | null
  maxParallel?: number | null
  enabled?: boolean
  nodes: SaveDagNode[]
  edges: SaveDagEdge[]
}

export interface PatchDagPayload {
  name?: string
  enabled?: boolean
  failurePolicy?: string
  timeoutSec?: number | null
  maxParallel?: number | null
}

export interface DagRunView {
  id: number
  dagId: number
  dagVersion: number
  teamId: number
  repositoryId: number | null
  status: string
  failurePolicy: FailurePolicy
  params: Record<string, unknown> | null
  triggeredBy: number | null
  rerunOf: number | null
  rerunMode: string | null
  startedAt: string | null
  finishedAt: string | null
  createdAt: string | null
  updatedAt: string | null
}

export interface RunNodeView {
  nodeId: number
  name: string
  status: string
  attempt: number
  taskId: number | null
  priority: number
  topoSeq: number
  queuedAt: string | null
  startedAt: string | null
  finishedAt: string | null
  error: string | null
  skipReason: string | null
}

export interface RunEdgeView {
  id?: number | null
  fromNodeId: number
  toNodeId: number
  from?: string | null
  to?: string | null
}

export interface RunDetailView {
  run: DagRunView
  nodes: RunNodeView[]
  edges: RunEdgeView[]
}

export interface GraphNodeView {
  nodeId: number
  name: string
  nodeType: string
  scriptId: number | null
  scriptVersion: number | null
  sqlText: string | null
  connectionId: number | null
  priority: number
  topoSeq: number
  orderIndex: number
  status: string
  attempt: number
  taskId: number | null
  queuedAt: string | null
  startedAt: string | null
  finishedAt: string | null
  error: string | null
  skipReason: string | null
}

export interface GraphEdgeView {
  fromNodeId: number
  toNodeId: number
  from: string | null
  to: string | null
}

export interface GraphView {
  run: DagRunView
  nodes: GraphNodeView[]
  edges: GraphEdgeView[]
  layout: unknown
}

export interface TimelineEntry {
  nodeId: number
  name: string
  status: string
  attempt: number
  taskId: number | null
  topoSeq: number
  queuedAt: string | null
  startedAt: string | null
  finishedAt: string | null
  error: string | null
  skipReason: string | null
}

export interface TimelineView {
  runId: number
  status: string
  startedAt: string | null
  finishedAt: string | null
  entries: TimelineEntry[]
}

export interface RerunPayload {
  mode: 'FAILED_AND_DOWNSTREAM' | 'FULL' | 'MANUAL' | string
  nodeIds?: number[]
}

/* ------------------------------- 数据目录 ------------------------------- */

export interface ColumnInfo {
  name: string
  type: string
  comment: string | null
}

export interface DdlView {
  database: string
  table: string
  ddl: string
}

export interface SampleView {
  taskId: number
  connectionId: number
  database: string
  table: string
  limit: number
  maxLimit: number
  taskType: string
  status: string
  createdAt: string
}

/* ------------------------------- 监控 / 运维 ------------------------------- */

export interface ProbeView {
  connectionId: number
  teamId: number | null
  connectionName: string
  status: string
  latencyMs: number
  errorSummary: string | null
  checkedAt: string | null
}

export interface HeapPressureView {
  host: string
  level: string
  ratio: number | null
  heapUsed: number
  heapMax: number
  blocksReadDispatch: boolean
  updatedAt: string | null
  reason: string | null
}

export interface AlertView {
  type: string
  severity: string
  message: string
  detail: Record<string, unknown> | null
}

export interface StuckRunView {
  runId: number
  dagId: number
  status: string
  ageSeconds: number
}

export interface OverviewView {
  generatedAt: string | null
  teamId: number | null
  tasksByStatus: Record<string, number>
  activeTotal: number
  activeByType: Record<string, number>
  queueDepth: number
  queuedByTeam: Record<string, number>
  activeByTeam: Record<string, number>
  waitReasons: Record<string, number>
  retryTotal: number
  lockExpiredTotal: number
  dagStuckSeconds: number
  dagStuckRuns: StuckRunView[]
  crossTeamAccessDenied: number
  alerts: AlertView[]
  heapPressure: HeapPressureView[]
}

export interface RunbookView {
  id: string
  title: string
  category: string
  dangerLevel: string
  symptom: string
  steps: string[]
  commands: string[]
  warnings: string[]
  autoExecuted: boolean
}

export interface RunbookListView {
  commandsDisplayOnly: boolean
  runbooks: RunbookView[]
}

export type OpsActionType = 'CLEAN_WAREHOUSE' | 'RESTART_HIVE' | 'BACKUP_DATABASE'

export interface OpsActionPayload {
  action: OpsActionType
  confirm: boolean
  note: string
  target?: string
}

export interface OpsActionView {
  action: string
  actionLabel: string
  auditAction: string
  auditRecorded: boolean
  executed: boolean
  severity: string
  message: string
  guidance: string
  requestedAt: string | null
}
