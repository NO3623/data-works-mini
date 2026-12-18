/** 时间、耗时、字节数格式化工具。 */

function pad(value: number): string {
  return value < 10 ? `0${value}` : String(value)
}

/** 解析后端返回的 ISO 时间；无时区的 LocalDateTime 字符串按本地时间处理。 */
export function parseTime(value: string | null | undefined): Date | null {
  if (!value) return null
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return null
  return date
}

/** 格式化为 YYYY-MM-DD HH:mm:ss（本地时区）。 */
export function formatTime(value: string | null | undefined): string {
  const date = parseTime(value)
  if (!date) return '—'
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(
    date.getMinutes(),
  )}:${pad(date.getSeconds())}`
}

export function formatTimeShort(value: string | null | undefined): string {
  const date = parseTime(value)
  if (!date) return '—'
  return `${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

/** 把毫秒时长格式化为易读文本。 */
export function formatDurationMs(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || Number.isNaN(ms) || ms < 0) return '—'
  if (ms < 1000) return `${Math.round(ms)} 毫秒`
  const totalSeconds = Math.floor(ms / 1000)
  if (totalSeconds < 60) return `${(ms / 1000).toFixed(1)} 秒`
  const minutes = Math.floor(totalSeconds / 60)
  const seconds = totalSeconds % 60
  if (minutes < 60) return `${minutes} 分 ${seconds} 秒`
  const hours = Math.floor(minutes / 60)
  return `${hours} 小时 ${minutes % 60} 分`
}

/** 两个时间点之间的耗时；end 缺省时用 now。 */
export function durationBetween(start: string | null | undefined, end: string | null | undefined, nowMs?: number): number | null {
  const startDate = parseTime(start)
  if (!startDate) return null
  const endMs = end ? parseTime(end)?.getTime() : nowMs ?? Date.now()
  if (endMs === undefined || endMs === null || Number.isNaN(endMs)) return null
  return Math.max(0, endMs - startDate.getTime())
}

/** 秒数格式化为中文时长。 */
export function formatSeconds(seconds: number | null | undefined): string {
  if (seconds === null || seconds === undefined || Number.isNaN(seconds)) return '—'
  return formatDurationMs(seconds * 1000)
}

export function formatBytes(bytes: number | null | undefined): string {
  if (bytes === null || bytes === undefined || Number.isNaN(bytes)) return '—'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`
}

export function formatCell(value: unknown): string {
  if (value === null || value === undefined) return 'NULL'
  if (typeof value === 'object') {
    try {
      return JSON.stringify(value)
    } catch {
      return String(value)
    }
  }
  if (typeof value === 'boolean') return value ? 'true' : 'false'
  return String(value)
}

/** 安全解析 JSON 字符串为字符串数组（后端 columns/partitions 等字段为 JSON 文本）。 */
export function parseStringArray(text: string | null | undefined): string[] {
  if (!text) return []
  try {
    const parsed: unknown = JSON.parse(text)
    if (Array.isArray(parsed)) {
      return parsed.map((item) => (typeof item === 'string' ? item : JSON.stringify(item)))
    }
    return []
  } catch {
    return []
  }
}

/** 安全解析 JSON 数组为对象数组（样例 sample 字段）。 */
export function parseObjectArray(text: string | null | undefined): Record<string, unknown>[] {
  if (!text) return []
  try {
    const parsed: unknown = JSON.parse(text)
    if (Array.isArray(parsed)) {
      return parsed.map((item) => (item && typeof item === 'object' ? (item as Record<string, unknown>) : { value: item }))
    }
    return []
  } catch {
    return []
  }
}

export function truncate(text: string, max = 80): string {
  if (text.length <= max) return text
  return `${text.slice(0, max)}…`
}

export function isActiveTaskStatus(status: string | null | undefined): boolean {
  const s = (status ?? '').toUpperCase()
  return s === 'QUEUED' || s === 'WAITING' || s === 'RUNNING'
}

export function isActiveRunStatus(status: string | null | undefined): boolean {
  const s = (status ?? '').toUpperCase()
  return s === 'QUEUED' || s === 'RUNNING' || s === 'PAUSED'
}

export function isTerminalTaskStatus(status: string | null | undefined): boolean {
  const s = (status ?? '').toUpperCase()
  return s === 'SUCCESS' || s === 'FAILED' || s === 'TIMEOUT' || s === 'CANCELLED' || s === 'INTERRUPTED'
}
