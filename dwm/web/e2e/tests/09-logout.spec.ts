import { test, expect } from './fixtures'
import { expectMessage, clickMessageBoxButton, loginAsAdminWithTeam, shot, unexpectedDiagnostics } from './helpers'

/** 场景 9：退出登录后回到登录页，再次访问 /teams 被拦截。 */
test.describe('09 退出登录与会话失效', () => {
  test('退出登录 → /login；随后访问 /teams 被重定向回 /login 且无团队数据', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await expect(page).toHaveURL(/\/projects/)

    // 打开右上角用户菜单 → 退出登录 → 二次确认
    await page.locator('.user-chip').click()
    const menuItem = page.locator('.el-dropdown-menu__item').filter({ hasText: '退出登录' }).first()
    await expect(menuItem).toBeVisible()
    await menuItem.click()
    await clickMessageBoxButton(page, '退出')
    await expectMessage(page, '已退出登录')
    await expect(page).toHaveURL(/\/login/)
    await expect(page.getByRole('heading', { name: '登录', exact: true })).toBeVisible()
    await shot(page, '09-logout-login-page')

    // 会话已注销：/auth/me 返回 401（使用浏览器会话 Cookie 直接请求）
    const meResp = await page.request.get('/api/v1/auth/me')
    expect(meResp.status(), '退出登录后 /auth/me 应返回 401').toBe(401)

    // 再访问受保护路由仍被拦截
    await page.goto('/teams')
    await expect(page).toHaveURL(/\/login/)
    await expect(page).toHaveURL(/redirect=(%2F|\/)teams/)
    await expect(page.getByRole('heading', { name: '登录', exact: true })).toBeVisible()
    await expect(page.locator('.team-card')).toHaveCount(0)
    await expect(page.locator('body')).not.toContainText('Smoke Test Team')
    await shot(page, '09-protected-after-logout')

    expect(
      unexpectedDiagnostics(diag, { statuses: [401], console: [/status of 401/] }),
      '退出登录流程不应出现脚本错误或 5xx',
    ).toEqual({ consoleErrors: [], pageErrors: [], failedRequests: [] })
  })
})
