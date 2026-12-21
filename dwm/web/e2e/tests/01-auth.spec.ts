import { test, expect } from './fixtures'
import {
  ADMIN_USERNAME,
  expectMessage,
  fillLoginForm,
  gotoLogin,
  requireAdminPassword,
  shot,
  submitLogin,
  unexpectedDiagnostics,
} from './helpers'

/**
 * 场景 1：未登录重定向 / 错误密码提示 / 正确登录。
 * 说明：登录前后未认证的 /auth/me 会返回 401，浏览器会记录一条 401 资源加载 console error，属预期。
 */
test.describe('01 认证与访问控制', () => {
  test('未登录访问受保护路由 /teams 被重定向到 /login 并携带 redirect', async ({ page, diag }) => {
    await page.goto('/teams')

    await expect(page).toHaveURL(/\/login/)
    await expect(page).toHaveURL(/redirect=(%2F|\/)teams/)
    await expect(page.getByRole('heading', { name: 'data-works-mini' })).toBeVisible()
    await expect(page.getByRole('heading', { name: '登录', exact: true })).toBeVisible()
    // 未登录时不应渲染任何团队卡片
    await expect(page.locator('.team-card')).toHaveCount(0)

    await shot(page, '01-unauth-redirect-login')
    expect(
      unexpectedDiagnostics(diag, { statuses: [401], console: [/status of 401/] }),
      '未登录重定向过程不应出现脚本错误或 5xx',
    ).toEqual({ consoleErrors: [], pageErrors: [], failedRequests: [] })
  })

  test('错误密码登录提示「用户名或密码错误」且不锁定账号，随后正确密码可登录', async ({ page, diag }) => {
    await gotoLogin(page)
    await fillLoginForm(page, ADMIN_USERNAME, 'WrongPass#2026!')
    await submitLogin(page)

    const danger = page.locator('.hint-box.danger:visible')
    await expect(danger).toBeVisible()
    await expect(danger).toContainText('用户名或密码错误')
    await expect(page).toHaveURL(/\/login/)
    await expect(page.locator('.team-card')).toHaveCount(0)
    await shot(page, '01-login-wrong-password')

    // 连续第二次错误密码：仍应是凭据错误（系统不锁定账号，不出现锁定/限流提示）
    await page.getByPlaceholder('密码', { exact: true }).fill('AnotherWrong#2026')
    await submitLogin(page)
    await expect(page.locator('.hint-box.danger:visible')).toContainText('用户名或密码错误')
    await expect(page.locator('.hint-box.danger:visible')).not.toContainText(/锁定|停用|disabled|locked/i)

    // 正确密码登录成功，进入团队页
    await page.getByPlaceholder('密码', { exact: true }).fill(requireAdminPassword())
    await submitLogin(page)
    await expectMessage(page, `欢迎回来，${ADMIN_USERNAME}`)
    await expect(page).toHaveURL(/\/teams/)
    await expect(page.getByRole('heading', { name: '我的团队' })).toBeVisible()
    await expect(page.locator('.user-chip')).toContainText(ADMIN_USERNAME)
    await shot(page, '01-login-success-teams')

    expect(
      unexpectedDiagnostics(diag, { statuses: [401], console: [/status of 401/] }),
      '登录流程不应出现脚本错误或 5xx',
    ).toEqual({ consoleErrors: [], pageErrors: [], failedRequests: [] })
  })
})
