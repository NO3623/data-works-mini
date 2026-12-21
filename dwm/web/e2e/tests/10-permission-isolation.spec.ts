import { test, expect } from './fixtures'
import {
  EXISTING_TEAM_NAME,
  expectMessage,
  gotoLogin,
  shot,
  submitLogin,
  unexpectedDiagnostics,
  uniqueSuffix,
} from './helpers'

/**
 * 场景 10：通过界面注册普通用户 → 该用户看不到 admin 的团队（空列表）→ 访问 admin 资源在 UI 被拦截、
 * 在 API 层返回 404（非成员不暴露资源是否存在）。
 */
test.describe('10 普通用户注册与权限隔离', () => {
  test('界面注册新用户并登录：团队列表为空；访问 /projects、/team 被拦截；API 访问 admin 团队返回 404', async ({
    page,
    diag,
  }) => {
    const suffix = uniqueSuffix('u')
    const username = `e2e_${suffix}`
    const password = 'E2eUser#2026Pw'

    await gotoLogin(page)
    // 切到「注册」标签页
    await page.getByRole('tab', { name: '注册', exact: true }).click()
    const registerForm = page.locator('.el-tab-pane:visible form')
    await expect(registerForm).toBeVisible()
    await registerForm.getByPlaceholder('3–64 个字符').fill(username)
    await registerForm.getByPlaceholder('例如：张三').fill(`E2E 用户 ${suffix}`)
    await registerForm.getByPlaceholder('8–128 个字符').fill(password)
    await registerForm.getByPlaceholder('再次输入密码').fill(password)
    await shot(page, '10-register-form')
    await registerForm.getByRole('button', { name: '注册', exact: true }).click()

    await expectMessage(page, '注册成功，请使用新账号登录', 30_000)
    // 注册后应自动切回登录页签并回填用户名
    await expect(page.getByPlaceholder('用户名', { exact: true })).toHaveValue(username)
    await page.getByPlaceholder('密码', { exact: true }).fill(password)
    await submitLogin(page)
    await expectMessage(page, `欢迎回来，${username}`)
    await expect(page).toHaveURL(/\/teams/)
    await expect(page.getByRole('heading', { name: '我的团队' })).toBeVisible()

    // 新用户不属于任何团队：空列表 + 空态文案，且看不到 admin 的团队
    await expect(page.locator('.team-card')).toHaveCount(0, { timeout: 20_000 })
    await expect(page.locator('body')).toContainText('你还没有加入任何团队')
    await expect(page.locator('body')).not.toContainText(EXISTING_TEAM_NAME)
    await expect(page.locator('body')).not.toContainText('smoke')
    // 右上角角色标签不应显示平台 ADMIN
    await expect(page.locator('.user-chip')).not.toContainText('ADMIN')
    await shot(page, '10-normal-user-empty-teams')

    // 受保护路由（需要团队）被守卫拦截回 /teams
    await page.goto('/projects')
    await expect(page).toHaveURL(/\/teams\?needTeam=1|\/teams/)
    await expect(page.locator('.team-card')).toHaveCount(0)

    await page.goto('/team')
    await expect(page).toHaveURL(/\/teams\?needTeam=1|\/teams/)

    await page.goto('/repositories/1')
    await expect(page).toHaveURL(/\/teams\?needTeam=1|\/teams/)

    // API 层权限隔离：非成员访问团队 1 资源返回 404 TEAM_RESOURCE_NOT_FOUND
    const projectsResp = await page.request.get('/api/v1/teams/1/projects')
    expect(projectsResp.status(), '非成员访问团队项目列表应为 404').toBe(404)
    const projectsBody = (await projectsResp.json()) as { code: string }
    expect(projectsBody.code).toBe('TEAM_RESOURCE_NOT_FOUND')

    const membersResp = await page.request.get('/api/v1/teams/1/members')
    expect(membersResp.status(), '非成员访问团队成员列表应为 404').toBe(404)

    const executionsResp = await page.request.get('/api/v1/teams/1/executions')
    expect(executionsResp.status(), '非成员访问团队执行历史应为 404').toBe(404)

    const globalMonitorResp = await page.request.get('/api/v1/monitor/overview')
    expect(globalMonitorResp.status(), '非 ADMIN 访问全局监控应为 403').toBe(403)

    const teamsResp = await page.request.get('/api/v1/teams')
    expect(teamsResp.status()).toBe(200)
    const teamsBody = (await teamsResp.json()) as { data: { id: number }[] }
    expect(teamsBody.data, '普通用户的团队列表应为空').toEqual([])

    await shot(page, '10-normal-user-isolation')

    // 404/403 会由浏览器记录为资源加载失败 console error，其余不应有脚本错误
    expect(
      unexpectedDiagnostics(diag, { statuses: [403, 404], console: [/status of 40[34]/] }),
      '普通用户隔离流程不应出现脚本错误或 5xx',
    ).toEqual({ consoleErrors: [], pageErrors: [], failedRequests: [] })
  })
})
