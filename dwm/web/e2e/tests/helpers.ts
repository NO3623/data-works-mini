import { expect, type Locator, type Page } from '@playwright/test'
import * as fs from 'node:fs'
import * as path from 'node:path'
import type { Diagnostics } from './fixtures'

/* ------------------------------- 常量（当前环境既有数据） ------------------------------- */

// 凭据不写入仓库：运行前通过环境变量提供 E2E_ADMIN_USERNAME / E2E_ADMIN_PASSWORD（由部署方本地保管）。
export const ADMIN_USERNAME = process.env.E2E_ADMIN_USERNAME || 'admin'
export const ADMIN_PASSWORD = process.env.E2E_ADMIN_PASSWORD || ''

export const TEAM_ID = 1
export const EXISTING_TEAM_NAME = 'Smoke Test Team'
export const EXISTING_TEAM_CODE = 'smoke'
export const EXISTING_CONNECTION = 'hive-it'
export const EXISTING_PROJECT_CODE = 'smoke_proj'
export const EXISTING_REPO_NAME = 'smoke_repo'
export const EXISTING_SCRIPT_NAME = 'it_select1'
export const EXISTING_DAG_NAME = 'it_smoke_dag'
export const EXISTING_DAG_RUN_ID = 3
export const HIVE_DB = 'smoke_tst_smoke'
export const HIVE_TABLE = 'it_smoke'

export const API_PREFIX = '/api/v1'
const ARTIFACT_DIR = path.resolve(__dirname, '..', 'artifacts', 'screenshots')

/* --------------------------------- 唯一后缀 / 证据 --------------------------------- */

/** 唯一后缀：时间戳 base36 + 随机两位，用于隔离每次运行创建的数据。 */
export function uniqueSuffix(prefix = 'e2e'): string {
  const stamp = Date.now().toString(36)
  const rand = Math.floor(Math.random() * 36 ** 2)
    .toString(36)
    .padStart(2, '0')
  return `${prefix}${stamp}${rand}`.toLowerCase()
}

/** 保存全页截图到 artifacts/screenshots（作为人工可查的证据，不参与断言）。 */
export async function shot(page: Page, name: string, fullPage = true): Promise<string> {
  fs.mkdirSync(ARTIFACT_DIR, { recursive: true })
  const target = path.join(ARTIFACT_DIR, `${name}.png`)
  await page.screenshot({ path: target, fullPage })
  return target
}

/* ---------------------------------- 登录与团队 ---------------------------------- */

export async function gotoLogin(page: Page): Promise<void> {
  await page.goto('/login')
  await expect(page.getByRole('heading', { name: '登录', exact: true })).toBeVisible()
}

export async function fillLoginForm(page: Page, username: string, password: string): Promise<void> {
  // 登录页同时渲染了注册页签的输入框（placeholder 含「再次输入密码」），必须用 exact 精确匹配
  await page.getByPlaceholder('用户名', { exact: true }).fill(username)
  await page.getByPlaceholder('密码', { exact: true }).fill(password)
}

export async function submitLogin(page: Page): Promise<void> {
  await page.getByRole('button', { name: '登录', exact: true }).click()
}

export function requireAdminPassword(): string {
  if (!ADMIN_PASSWORD) {
    throw new Error('缺少环境变量 E2E_ADMIN_PASSWORD：请由部署方本地提供管理员口令后重跑（凭据不写入仓库）。')
  }
  return ADMIN_PASSWORD
}

/** 通过真实登录表单登录 admin，并等待进入 /teams。 */
export async function loginAsAdmin(page: Page): Promise<void> {
  await gotoLogin(page)
  await fillLoginForm(page, ADMIN_USERNAME, requireAdminPassword())
  await submitLogin(page)
  await expect(page).toHaveURL(/\/teams/)
  await expect(page.getByRole('heading', { name: '我的团队' })).toBeVisible()
}

export function teamCard(page: Page, teamName = EXISTING_TEAM_NAME): Locator {
  return page.locator('.team-card').filter({ hasText: teamName })
}

/** 在 /teams 页确保目标团队是「当前团队」；未选中时点击卡片上的「切换为当前团队」。 */
export async function ensureTeamSelected(page: Page, teamName = EXISTING_TEAM_NAME): Promise<void> {
  await page.goto('/teams')
  const card = teamCard(page, teamName)
  await expect(card).toBeVisible({ timeout: 20_000 })
  if ((await card.locator('.current-badge').count()) === 0) {
    await card.getByRole('button', { name: '切换为当前团队' }).click()
    // 切换成功后默认跳转到 /projects
    await expect(page).toHaveURL(/\/projects/)
    await expect(page.locator('.team-switch')).toContainText(teamName)
  }
}

/** 登录 admin 并选好当前团队，返回时停在 /projects。 */
export async function loginAsAdminWithTeam(page: Page): Promise<void> {
  await loginAsAdmin(page)
  await ensureTeamSelected(page)
}

/* ---------------------------------- 页面通用操作 ---------------------------------- */

/** 按 label.field 的可见文案定位其中的 el-select。 */
export function fieldSelect(page: Page, fieldLabel: string | RegExp): Locator {
  return page.locator('label.field').filter({ hasText: fieldLabel }).locator('.el-select').first()
}

/** 打开 el-select 下拉并点选指定文本的选项。 */
export async function pickOption(page: Page, select: Locator, optionText: string | RegExp): Promise<void> {
  await select.click()
  const dropdown = page.locator('.el-select-dropdown:visible').last()
  await expect(dropdown).toBeVisible()
  const option = dropdown.locator('.el-select-dropdown__item').filter({ hasText: optionText }).first()
  await expect(option).toBeVisible()
  await option.click()
  await expect(dropdown).toBeHidden()
}

/** 等待 Element Plus 顶部消息条出现（文案匹配）。 */
export async function expectMessage(page: Page, text: string | RegExp, timeout = 20_000): Promise<void> {
  const message = page.locator('.el-message').filter({ hasText: text }).first()
  await expect(message).toBeVisible({ timeout })
}

/** 点击 ElMessageBox 二次确认框中的按钮（按按钮文案）。 */
export async function clickMessageBoxButton(page: Page, buttonText: string | RegExp): Promise<void> {
  const box = page.locator('.el-message-box').last()
  await expect(box).toBeVisible()
  await box.locator('.el-message-box__btns').getByRole('button', { name: buttonText }).click()
}

/** 定位包含指定文本的表格行。 */
export function tableRow(page: Page, text: string | RegExp): Locator {
  return page.locator('.el-table__row').filter({ hasText: text })
}

/* ---------------------------------- 诊断断言 ---------------------------------- */

export interface AllowDiagnostics {
  /** 允许出现的 API 响应状态码（例如故意触发的 400/401/404） */
  statuses?: number[]
  /** 允许出现的 console error 文本正则（例如 401 资源加载失败） */
  console?: RegExp[]
  /** 允许出现的失败请求 URL 正则 */
  urls?: RegExp[]
}

/**
 * 过滤掉「预期内」的诊断项，返回真正意外的问题；测试中用 toEqual 空对象断言。
 * - net::ERR_ABORTED 是页面跳转打断在途请求的正常现象，不计入失败。
 * - console 中「status of 401」默认白名单：登录页每次启动都会探测 GET /auth/me，未登录返回 401 属预期。
 */
export function unexpectedDiagnostics(
  diag: Diagnostics,
  allow: AllowDiagnostics = {},
): { consoleErrors: string[]; pageErrors: string[]; failedRequests: Diagnostics['failedRequests'] } {
  const allowedStatuses = new Set(allow.statuses ?? [])
  const consoleAllow = [/status of 401/, ...(allow.console ?? [])]
  const consoleErrors = diag.consoleErrors.filter((text) => !consoleAllow.some((re) => re.test(text)))
  const failedRequests = diag.failedRequests.filter((item) => {
    if (item.failure === 'net::ERR_ABORTED') return false
    if (item.status !== undefined && allowedStatuses.has(item.status)) return false
    if ((allow.urls ?? []).some((re) => re.test(item.url))) return false
    return true
  })
  return { consoleErrors, pageErrors: diag.pageErrors, failedRequests }
}

/** 统计某个 API 路径模式的成功响应（真实接口调用留痕）。 */
export function apiCalls(diag: Diagnostics, urlPattern: RegExp): { method: string; url: string; status: number }[] {
  return diag.apiResponses.filter((item) => urlPattern.test(item.url))
}
