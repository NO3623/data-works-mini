/** 状态、错误码、等待原因等中文映射与颜色等级（供 StatusTag / 各视图共用）。 */

export type Tone = 'green' | 'blue' | 'amber' | 'red' | 'gray' | 'purple' | 'orange' | 'cyan'

export interface StatusMeta {
  label: string
  tone: Tone
  hint?: string
}

export const TASK_STATUS: Record<string, StatusMeta> = {
  QUEUED: { label: '排队中', tone: 'amber' },
  WAITING: { label: '等待中', tone: 'amber' },
  RUNNING: { label: '运行中', tone: 'blue' },
  SUCCESS: { label: '成功', tone: 'green' },
  FAILED: { label: '失败', tone: 'red' },
  TIMEOUT: { label: '超时', tone: 'red' },
  CANCELLED: { label: '已取消', tone: 'gray' },
  INTERRUPTED: { label: '已中断', tone: 'purple' },
}

export const DAG_RUN_STATUS: Record<string, StatusMeta> = {
  QUEUED: { label: '排队中', tone: 'amber' },
  RUNNING: { label: '运行中', tone: 'blue' },
  PAUSED: { label: '已暂停', tone: 'orange', hint: 'PAUSE_ON_FAILURE 策略下存在失败节点，等待人工重试或跳过' },
  SUCCESS: { label: '成功', tone: 'green' },
  FAILED: { label: '失败', tone: 'red' },
  PARTIAL_SUCCESS: {
    label: '部分成功',
    tone: 'orange',
    hint: 'CONTINUE_ON_FAILURE 策略下有节点失败，但其余分支已完成；不等同于完全成功',
  },
  CANCELLED: { label: '已取消', tone: 'gray' },
  INTERRUPTED: { label: '已中断', tone: 'purple' },
}

export const DAG_NODE_STATUS: Record<string, StatusMeta> = {
  PENDING: { label: '待执行', tone: 'gray' },
  BLOCKED: { label: '阻塞', tone: 'amber' },
  QUEUED: { label: '排队中', tone: 'amber' },
  RUNNING: { label: '运行中', tone: 'blue' },
  SUCCESS: { label: '成功', tone: 'green' },
  FAILED: { label: '失败', tone: 'red' },
  SKIPPED: { label: '已跳过', tone: 'gray' },
  CANCELLED: { label: '已取消', tone: 'gray' },
  INTERRUPTED: { label: '已中断', tone: 'purple' },
  WAITING: { label: '待执行', tone: 'gray' },
  READY: { label: '待执行', tone: 'gray' },
  TIMEOUT: { label: '失败', tone: 'red' },
}

export function taskStatusMeta(status: string | null | undefined): StatusMeta {
  if (!status) return { label: '未知', tone: 'gray' }
  return TASK_STATUS[status.toUpperCase()] ?? { label: status, tone: 'gray' }
}

export function dagRunStatusMeta(status: string | null | undefined): StatusMeta {
  if (!status) return { label: '未知', tone: 'gray' }
  return DAG_RUN_STATUS[status.toUpperCase()] ?? { label: status, tone: 'gray' }
}

export function dagNodeStatusMeta(status: string | null | undefined): StatusMeta {
  if (!status) return { label: '未知', tone: 'gray' }
  return DAG_NODE_STATUS[status.toUpperCase()] ?? { label: status, tone: 'gray' }
}

export const WAIT_REASON: Record<string, string> = {
  GLOBAL_SLOT: '全局槽位',
  TEAM_QUOTA: '团队配额',
  TEAM_PAUSED: '团队已暂停',
  REPOSITORY_QUOTA: '代码库配额',
  DAG_QUOTA: 'DAG 并行配额',
  LOCK: '等待锁',
  HEAP_PRESSURE: '堆压力保护',
}

export function waitReasonLabel(reason: string | null | undefined): string {
  if (!reason) return '—'
  return WAIT_REASON[reason.toUpperCase()] ?? reason
}

export const TASK_TYPE_LABEL: Record<string, string> = {
  READ: '只读 (READ)',
  WRITE: '写入 (WRITE)',
}

export function taskTypeLabel(type: string | null | undefined): string {
  if (!type) return '—'
  return TASK_TYPE_LABEL[type.toUpperCase()] ?? type
}

export const ROLE_LABEL: Record<string, string> = {
  ADMIN: '管理员',
  DEVELOPER: '开发人员',
  TESTER: '测试人员',
  VIEWER: '只读人员',
}

export function roleLabel(role: string | null | undefined): string {
  if (!role) return '未知角色'
  return ROLE_LABEL[role.toUpperCase()] ?? role
}

export const ROLE_RANK: Record<string, number> = { VIEWER: 1, TESTER: 2, DEVELOPER: 3, ADMIN: 4 }

export function roleRank(role: string): number {
  return ROLE_RANK[role.toUpperCase()] ?? 0
}

export const FAILURE_POLICY_LABEL: Record<string, string> = {
  STOP_ON_FAILURE: '失败即停止（STOP_ON_FAILURE）',
  CONTINUE_ON_FAILURE: '失败继续（CONTINUE_ON_FAILURE）',
  PAUSE_ON_FAILURE: '失败暂停（PAUSE_ON_FAILURE）',
}

export function failurePolicyLabel(policy: string | null | undefined): string {
  if (!policy) return '—'
  return FAILURE_POLICY_LABEL[policy.toUpperCase()] ?? policy
}

export const RERUN_MODE_LABEL: Record<string, string> = {
  FAILED_AND_DOWNSTREAM: '失败节点及下游（FAILED_AND_DOWNSTREAM）',
  FULL: '全部节点（FULL）',
  MANUAL: '手动选择节点（MANUAL）',
}

export function rerunModeLabel(mode: string | null | undefined): string {
  if (!mode) return '—'
  return RERUN_MODE_LABEL[mode.toUpperCase()] ?? mode
}

export const HEAP_LEVEL_LABEL: Record<string, string> = {
  NORMAL: '正常 NORMAL',
  WARN: '警告 WARN',
  CRITICAL: '严重 CRITICAL',
  UNKNOWN: '未知 UNKNOWN',
}

export function heapLevelLabel(level: string | null | undefined): string {
  if (!level) return '未知 UNKNOWN'
  return HEAP_LEVEL_LABEL[level.toUpperCase()] ?? level
}

export function heapLevelTone(level: string | null | undefined): Tone {
  switch ((level ?? '').toUpperCase()) {
    case 'NORMAL':
      return 'green'
    case 'WARN':
      return 'amber'
    case 'CRITICAL':
      return 'red'
    default:
      return 'gray'
  }
}

export const ALERT_TYPE_LABEL: Record<string, string> = {
  TEAM_ACTIVE_HIGH: '团队活跃任务过高',
  DAG_STUCK: '作业 DAG 运行卡住',
  HEAP_PRESSURE: '堆压力告警',
}

export function alertTypeLabel(type: string | null | undefined): string {
  if (!type) return '告警'
  return ALERT_TYPE_LABEL[type.toUpperCase()] ?? type
}

export const ERROR_CODE_HINT: Record<string, string> = {
  LOCK_WAIT_TIMEOUT: '等待锁超时：有其他写任务占用锁',
  TIMEOUT: '查询执行超时',
  INTERRUPTED: '平台重启导致执行中断',
  CROSS_TEAM_ACCESS_DENIED: '跨团队库引用被拦截',
  INVALID_SQL: 'SQL 解析失败',
  UNQUALIFIED_TABLE: '表名未限定库',
  DDL_CONFIRM_REQUIRED: '危险 DDL 需要显式确认',
  HIVE_UNAVAILABLE: 'Hive 不可达或查询失败',
  CANCELLED: '用户取消',
  INTERNAL_ERROR: '内部错误',
}

export function errorCodeLabel(code: string | null | undefined): string {
  if (!code) return '—'
  const hint = ERROR_CODE_HINT[code.toUpperCase()]
  return hint ? `${code}（${hint}）` : code
}

export const PROBE_STATUS_LABEL: Record<string, string> = {
  UP: 'UP 正常',
  DOWN: 'DOWN 不可达',
  UNKNOWN: 'UNKNOWN 未知',
}

export function probeStatusLabel(status: string | null | undefined): string {
  if (!status) return 'UNKNOWN'
  return PROBE_STATUS_LABEL[status.toUpperCase()] ?? status
}

export const OPS_ACTION_OPTIONS = [
  { value: 'BACKUP_DATABASE', label: '申请备份数据库（BACKUP_DATABASE）' },
  { value: 'RESTART_HIVE', label: '申请重启 Hive 容器（RESTART_HIVE）' },
  { value: 'CLEAN_WAREHOUSE', label: '申请清理 Hive warehouse 数据（CLEAN_WAREHOUSE）' },
] as const

export const OPS_ACTION_RISK: Record<string, string> = {
  BACKUP_DATABASE: '平台仅记录审计，需人工执行 PostgreSQL 备份与主密钥副本保存。',
  RESTART_HIVE: '重启会中断当前所有 Hive 查询；请确认无运行中写任务并已备份。',
  CLEAN_WAREHOUSE: '清理 warehouse 会永久丢失 Hive 表数据且不可恢复；必须先完成备份与审批。',
}

export const WAIT_MODE_ORDER = [
  'GLOBAL_SLOT',
  'TEAM_QUOTA',
  'TEAM_PAUSED',
  'REPOSITORY_QUOTA',
  'DAG_QUOTA',
  'LOCK',
  'HEAP_PRESSURE',
]

export const SKIP_REASON_LABEL: Record<string, string> = {
  USER_SKIPPED: '人工跳过',
  UPSTREAM_FAILED: '上游节点失败',
  UPSTREAM_SKIPPED: '上游节点被跳过',
  UPSTREAM_INTERRUPTED: '上游节点被中断',
  UPSTREAM_CANCELLED: '上游节点被取消',
  DAG_STOPPED_ON_FAILURE: 'DAG 失败即停止（STOP_ON_FAILURE）',
  RUN_CANCELLED: 'DAG 运行被取消',
  NOT_IN_RERUN_SCOPE: '不在本次重跑范围内',
}

export function skipReasonLabel(reason: string | null | undefined): string {
  if (!reason) return '—'
  return SKIP_REASON_LABEL[reason.toUpperCase()] ?? reason
}
