import type { ApiEnvelope, CsrfInfo } from '@/types/api'

/** 所有后端接口的真实前缀（后端 server.servlet.context-path=/api/v1）。 */
export const API_BASE = '/api/v1'

export class ApiError extends Error {
  readonly status: number
  readonly code: string
  readonly data: unknown
  readonly traceId?: string

  constructor(status: number, code: string, message: string, data?: unknown, traceId?: string) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.data = data
    this.traceId = traceId
  }
}

let csrf: CsrfInfo | null = null
let csrfPromise: Promise<CsrfInfo> | null = null
let unauthorizedHandler: (() => void) | null = null

export function setUnauthorizedHandler(handler: () => void): void {
  unauthorizedHandler = handler
}

/** 登录/退出/注册后 session 变化，必须丢弃旧的 CSRF 令牌并重新拉取。 */
export function resetCsrf(): void {
  csrf = null
  csrfPromise = null
}

function isOkCode(code: string | undefined | null): boolean {
  if (!code) return false
  const normalized = String(code).toUpperCase()
  return normalized === 'OK' || normalized === '200'
}

function defaultHttpMessage(status: number): string {
  if (status === 400) return '请求参数不合法'
  if (status === 401) return '未登录或会话已过期'
  if (status === 403) return '无权限执行该操作'
  if (status === 404) return '资源不存在'
  if (status === 409) return '资源状态冲突'
  if (status === 429) return '请求过于频繁或队列已满'
  if (status === 503) return '依赖服务暂不可用'
  if (status >= 500) return '服务器内部错误'
  return `请求失败（HTTP ${status}）`
}

/**
 * 获取 Spring Security 的 CSRF 令牌。
 * 后端使用 HttpSessionCsrfTokenRepository（非 Cookie 方案）：先 GET /auth/csrf 得到
 * { headerName, parameterName, token }，所有非安全方法请求携带 headerName: token。
 */
export async function fetchCsrf(): Promise<CsrfInfo> {
  if (csrf) return csrf
  if (!csrfPromise) {
    csrfPromise = (async () => {
      let res: Response
      try {
        res = await fetch(`${API_BASE}/auth/csrf`, {
          method: 'GET',
          credentials: 'include',
          headers: { Accept: 'application/json' },
        })
      } catch {
        throw new ApiError(0, 'NETWORK_ERROR', '网络异常，无法连接服务器')
      }
      let envelope: ApiEnvelope<CsrfInfo> | null = null
      try {
        envelope = (await res.json()) as ApiEnvelope<CsrfInfo>
      } catch {
        envelope = null
      }
      if (!res.ok || !envelope || !envelope.data) {
        throw new ApiError(
          res.status,
          envelope?.code ?? `HTTP_${res.status}`,
          envelope?.message ?? '无法获取 CSRF 令牌，请刷新页面重试',
          undefined,
          envelope?.traceId,
        )
      }
      csrf = envelope.data
      return envelope.data
    })().finally(() => {
      csrfPromise = null
    })
  }
  return csrfPromise
}

/** 强制刷新 CSRF 令牌（遇到 403 疑似 CSRF 失败时使用）。 */
export async function refreshCsrf(): Promise<CsrfInfo> {
  csrf = null
  csrfPromise = null
  return fetchCsrf()
}

export interface RequestOptions {
  method?: string
  body?: unknown
  timeoutMs?: number
  /** 401 时不触发全局跳转（登录、/auth/me 探测使用）。 */
  skipAuthRedirect?: boolean
  signal?: AbortSignal
}

function isSafeMethod(method: string): boolean {
  return method === 'GET' || method === 'HEAD' || method === 'OPTIONS'
}

async function doRequest<T>(path: string, options: RequestOptions, csrfRetry: boolean): Promise<T> {
  const method = (options.method ?? 'GET').toUpperCase()
  const headers: Record<string, string> = { Accept: 'application/json' }
  const hasBody = options.body !== undefined
  if (hasBody) headers['Content-Type'] = 'application/json'
  if (!isSafeMethod(method)) {
    const info = await fetchCsrf()
    headers[info.headerName] = info.token
  }

  const controller = new AbortController()
  const timeoutMs = options.timeoutMs ?? 30000
  const timer = window.setTimeout(() => controller.abort(), timeoutMs)
  const onExternalAbort = () => controller.abort()
  if (options.signal) {
    if (options.signal.aborted) controller.abort()
    else options.signal.addEventListener('abort', onExternalAbort, { once: true })
  }

  let res: Response
  try {
    res = await fetch(`${API_BASE}${path}`, {
      method,
      credentials: 'include',
      headers,
      body: hasBody ? JSON.stringify(options.body) : undefined,
      signal: controller.signal,
    })
  } catch (error) {
    window.clearTimeout(timer)
    options.signal?.removeEventListener('abort', onExternalAbort)
    const err = error as Error
    if (err.name === 'AbortError') {
      if (options.signal?.aborted) throw new ApiError(0, 'ABORTED', '请求已取消')
      throw new ApiError(0, 'TIMEOUT', '请求超时，请稍后重试')
    }
    throw new ApiError(0, 'NETWORK_ERROR', '网络异常，无法连接服务器')
  }
  window.clearTimeout(timer)
  options.signal?.removeEventListener('abort', onExternalAbort)

  const rawText = await res.text()
  let envelope: ApiEnvelope<T> | null = null
  if (rawText) {
    try {
      const parsed: unknown = JSON.parse(rawText)
      if (parsed && typeof parsed === 'object' && 'code' in parsed) {
        envelope = parsed as ApiEnvelope<T>
      }
    } catch {
      envelope = null
    }
  }

  if (res.ok) {
    if (!envelope) {
      // 非包络响应（例如 204），按无数据处理
      return undefined as T
    }
    if (isOkCode(envelope.code)) return envelope.data
  }

  const code = envelope?.code ?? `HTTP_${res.status}`
  const message = envelope?.message ?? defaultHttpMessage(res.status)

  // 403 可能是 CSRF 令牌过期/缺失（Spring Security 返回 FORBIDDEN 包络），刷新令牌后重试一次
  if (res.status === 403 && !isSafeMethod(method) && csrfRetry) {
    try {
      await refreshCsrf()
    } catch {
      // 刷新失败则按原始 403 抛出
      throw new ApiError(res.status, code, message, envelope?.data, envelope?.traceId)
    }
    return doRequest<T>(path, options, false)
  }

  if (res.status === 401) {
    if (!options.skipAuthRedirect) unauthorizedHandler?.()
    throw new ApiError(401, code, message, envelope?.data, envelope?.traceId)
  }

  throw new ApiError(
    res.status,
    code,
    message || defaultHttpMessage(res.status),
    envelope?.data,
    envelope?.traceId,
  )
}

/** 统一请求：base=/api/v1，自动携带 Cookie、注入 CSRF、解包 ApiResponse、统一异常。 */
export function request<T>(path: string, options: RequestOptions = {}): Promise<T> {
  return doRequest<T>(path, options, true)
}

export function get<T>(path: string, options: Omit<RequestOptions, 'method' | 'body'> = {}): Promise<T> {
  return request<T>(path, { ...options, method: 'GET' })
}

export function post<T>(path: string, body?: unknown, options: Omit<RequestOptions, 'method' | 'body'> = {}): Promise<T> {
  return request<T>(path, { ...options, method: 'POST', body })
}

export function put<T>(path: string, body?: unknown, options: Omit<RequestOptions, 'method' | 'body'> = {}): Promise<T> {
  return request<T>(path, { ...options, method: 'PUT', body })
}

export function patch<T>(path: string, body?: unknown, options: Omit<RequestOptions, 'method' | 'body'> = {}): Promise<T> {
  return request<T>(path, { ...options, method: 'PATCH', body })
}

export function del<T>(path: string, options: Omit<RequestOptions, 'method' | 'body'> = {}): Promise<T> {
  return request<T>(path, { ...options, method: 'DELETE' })
}

function fieldErrorsFrom(data: unknown): string[] {
  if (!data || typeof data !== 'object') return []
  const result: string[] = []
  for (const [key, value] of Object.entries(data as Record<string, unknown>)) {
    if (typeof value === 'string' || typeof value === 'number') {
      result.push(`${key}: ${value}`)
    }
  }
  return result
}

/** 把异常转换成适合界面展示的中文提示（保留后端 message，并补充已知错误码的处置建议）。 */
export function describeError(error: unknown): string {
  if (!(error instanceof ApiError)) {
    if (error instanceof Error) return error.message || '操作失败'
    return '操作失败'
  }
  const hints: Record<string, string> = {
    REENCRYPT_IN_PROGRESS: '密钥重加密进行中，暂时禁止创建或修改连接，请稍后重试。',
    INVALID_JDBC_URL: 'JDBC URL 不合法：仅允许 jdbc:hive2:// 协议，且不得内嵌用户名/密码等敏感参数。',
    HOST_NOT_ALLOWED: 'JDBC URL 的主机端口不在服务端白名单内，请联系管理员确认允许的地址。',
    TEAM_ROLE_INSUFFICIENT: '当前团队角色不足，请切换具备权限的账号或联系团队管理员。',
    TEAM_RESOURCE_NOT_FOUND: '资源不存在，或你不是该团队成员。',
    QUEUE_FULL: '执行队列已满，请稍后重试。',
    DAG_RUN_ACTIVE: '该作业 DAG 已有活跃运行，请先等待其结束或取消后再触发。',
    DAG_DISABLED: '作业 DAG 已停用，启用后才能触发运行。',
    RERUN_MODE_NOT_ALLOWED: '对 SUCCESS 运行只允许选择 FULL 重跑。',
    NOT_DAG_NODE: '所选节点不属于该 DAG。',
    REPOSITORY_NOT_EMPTY: '代码库非空，不能软删除；可先清理内容或由团队管理员执行强制删除。',
    REPOSITORY_DELETED: '代码库已软删除或超过 30 天恢复期。',
    CROSS_TEAM_COPY_DENIED: '代码库只能复制到同一团队的项目。',
    OPS_CONFIRM_REQUIRED: '危险运维动作需要二次确认。',
    HIVE_UNAVAILABLE: 'Hive 当前不可达或查询失败，请稍后重试并查看运维指引。',
    CROSS_TEAM_ACCESS_DENIED: 'SQL 引用了其他团队的库，已被拒绝并记录审计。',
    INVALID_SQL: 'SQL 解析失败，请检查语法与库名前缀。',
    UNQUALIFIED_TABLE: '表名未限定库，且脚本中没有 USE 语句或默认库。',
    DDL_CONFIRM_REQUIRED: 'DROP DATABASE ... CASCADE 属于危险 DDL，需要显式确认（仅平台 ADMIN 可执行）。',
    LAST_LOCAL_ADMIN: '不能停用或降级最后一个本地管理员。',
    LAST_TEAM_ADMIN: '团队至少需要保留一名管理员，不能降级或移除唯一的管理员。',
    RATE_LIMITED: '请求过于频繁或登录失败次数过多，请稍后再试。',
    LOCK_WAIT_TIMEOUT: '等待锁超时：可能有其他写任务正在执行。',
    TIMEOUT: '查询执行超时。',
    INVALID_CREDENTIALS: '用户名或密码错误。',
    USERNAME_TAKEN: '用户名已存在。',
    USER_DISABLED: '用户已禁用。',
  }
  const base = error.message || hints[error.code] || '操作失败'
  const hint = hints[error.code]
  const fields = fieldErrorsFrom(error.data)
  let text = base
  if (hint && !base.includes(hint) && fields.length === 0) text = `${base}（${hint}）`
  if (fields.length > 0) text = `${base}：${fields.join('；')}`
  return text
}

/** 对 409 RESOURCE_NOT_EMPTY / REPOSITORY_NOT_EMPTY 的 data（脚本/样例/DAG 数量）做展示。 */
export function nonEmptyCounts(error: unknown): { scripts?: number; samples?: number; dags?: number } | null {
  if (!(error instanceof ApiError)) return null
  if (error.code !== 'REPOSITORY_NOT_EMPTY' && error.code !== 'RESOURCE_NOT_EMPTY') return null
  const data = error.data as Record<string, unknown> | null
  if (!data) return null
  const toNum = (value: unknown): number | undefined => (typeof value === 'number' ? value : undefined)
  return { scripts: toNum(data.scripts), samples: toNum(data.samples), dags: toNum(data.dags) }
}
