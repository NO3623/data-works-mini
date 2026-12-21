import { test, expect } from './fixtures'
import {
  EXISTING_TEAM_CODE,
  EXISTING_TEAM_NAME,
  expectMessage,
  loginAsAdmin,
  pickOption,
  shot,
  tableRow,
  teamCard,
  unexpectedDiagnostics,
  uniqueSuffix,
} from './helpers'

/** 场景 2：团队列表可见既有团队、切换当前团队、进入团队详情查看成员/角色。 */
test.describe('02 团队列表、切换与团队详情', () => {
  test('可见 Smoke Test Team；切换为当前团队；团队设置页可见成员与角色', async ({ page, diag }) => {
    await loginAsAdmin(page)

    // 新会话无当前团队：页面提示 + 卡片存在
    const card = teamCard(page)
    await expect(card).toBeVisible({ timeout: 20_000 })
    await expect(card).toContainText(EXISTING_TEAM_NAME)
    await expect(card.locator('.team-code')).toHaveText(EXISTING_TEAM_CODE)
    await expect(card.locator('.current-badge')).toHaveCount(0)
    await expect(page.locator('.hint-box.info').filter({ hasText: '尚未选择当前团队' })).toBeVisible()
    await shot(page, '02-teams-list-before-select')

    // 点击卡片「切换为当前团队」→ 选中团队并跳转到 /projects
    await card.getByRole('button', { name: '切换为当前团队' }).click()
    await expectMessage(page, `已选择团队：${EXISTING_TEAM_NAME}`)
    await expect(page).toHaveURL(/\/projects/)
    await expect(page.locator('.team-switch')).toContainText(EXISTING_TEAM_NAME)
    await expect(page.locator('.topbar-right')).toContainText('平台 ADMIN')
    await shot(page, '02-team-switched-projects')

    // 回到 /teams：卡片应标记为当前团队，按钮变为「已选中」
    await page.goto('/teams')
    const currentCard = teamCard(page)
    await expect(currentCard.locator('.current-badge')).toHaveText('当前团队')
    await expect(currentCard.getByRole('button', { name: '已选中' })).toBeDisabled()

    // 团队设置 → 团队详情：团队信息 + 成员列表 + 角色
    await currentCard.getByRole('button', { name: '团队设置' }).click()
    await expect(page).toHaveURL(/\/team$/)
    await expect(page.getByRole('heading', { name: '团队成员与设置' })).toBeVisible()

    const info = page.locator('.el-descriptions').first()
    await expect(info).toContainText(EXISTING_TEAM_NAME)
    await expect(info).toContainText(EXISTING_TEAM_CODE)
    await expect(info).toContainText('运行中')
    await expect(info).toContainText('ADMIN（视同全部角色）')

    const memberPanel = page.locator('.panel').filter({ hasText: '成员列表' })
    await expect(memberPanel.locator('.panel-title')).toContainText('共 1 人')
    const adminRow = tableRow(page, '管理员').first()
    await expect(adminRow).toBeVisible()
    await expect(adminRow).toContainText('1')
    await expect(adminRow).toContainText('admin（我）')
    await expect(adminRow).toContainText('管理员')
    await shot(page, '02-team-detail-members')

    expect(unexpectedDiagnostics(diag), '团队相关页面不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })

  test('按用户昵称添加成员、切换角色并移除；唯一管理员不能被降级', async ({ page, diag }) => {
    await loginAsAdmin(page)

    // 进入团队设置（同时把 Smoke Test Team 设为当前团队）
    const card = teamCard(page)
    await expect(card).toBeVisible({ timeout: 20_000 })
    await card.getByRole('button', { name: '团队设置' }).click()
    await expect(page).toHaveURL(/\/team$/)
    await expect(page.getByRole('heading', { name: '团队成员与设置' })).toBeVisible()

    const memberPanel = page.locator('.panel').filter({ hasText: '成员列表' })
    await expect(memberPanel.locator('.panel-title')).toContainText('共 1 人')

    // 仅一名管理员：移除按钮禁用 + 页面提示；接口层同样拒绝降级（409 LAST_TEAM_ADMIN）
    const adminRow = memberPanel.locator('.el-table__row').filter({ hasText: 'admin（我）' }).first()
    await expect(adminRow.getByRole('button', { name: '移除' })).toBeDisabled()
    await expect(memberPanel.locator('.sole-admin-tip')).toContainText('仅有一名管理员')

    const csrfRes = await page.request.get('/api/v1/auth/csrf')
    expect(csrfRes.ok()).toBeTruthy()
    const csrf = (await csrfRes.json()).data as { headerName: string; token: string }
    const demote = await page.request.patch('/api/v1/teams/1/members/1/role', {
      headers: { [csrf.headerName]: csrf.token },
      data: { teamRole: 'VIEWER' },
    })
    expect(demote.status()).toBe(409)
    expect((await demote.json()).code).toBe('LAST_TEAM_ADMIN')

    // 通过平台管理员接口创建一个带唯一昵称的用户，供本次添加使用
    const suffix = uniqueSuffix('e2e_nick')
    const username = `u_${suffix}`
    const nickname = `E2E 昵称 ${suffix}`
    const createUser = await page.request.post('/api/v1/users', {
      headers: { [csrf.headerName]: csrf.token },
      data: { username, password: 'E2ePass#2026x', displayName: nickname, globalRole: 'USER' },
    })
    expect(createUser.status()).toBe(201)

    // 按昵称添加为「测试人员」
    await memberPanel.getByRole('button', { name: '添加成员', exact: true }).click()
    const dialog = page.locator('.el-dialog').filter({ hasText: '添加团队成员' }).last()
    await expect(dialog).toBeVisible()
    await expect(dialog.locator('.dialog-guide')).toContainText('按用户昵称添加')
    const nicknameInput = dialog.locator('label.field').filter({ hasText: '用户昵称' }).locator('input')
    await nicknameInput.fill(nickname)
    await pickOption(
      page,
      dialog.locator('label.field').filter({ hasText: '团队角色' }).locator('.el-select'),
      '测试人员',
    )
    await dialog.getByRole('button', { name: '添加', exact: true }).click()
    await expectMessage(page, `已添加用户「${nickname}」为 测试人员`)
    await expect(dialog).toBeHidden()

    await expect(memberPanel.locator('.panel-title')).toContainText('共 2 人')
    const newRow = memberPanel.locator('.el-table__row').filter({ hasText: nickname }).first()
    await expect(newRow).toBeVisible()
    await expect(newRow).toContainText(username)
    await expect(newRow).toContainText('测试人员')
    await shot(page, '02-team-add-member-by-nickname')

    // 切换角色为「开发人员」
    await pickOption(page, newRow.locator('.el-select').first(), '开发人员')
    await expectMessage(page, `用户「${nickname}」角色已更新为 开发人员`)
    await expect(newRow).toContainText('开发人员')

    // 移除刚添加的成员，恢复团队为 1 人
    await newRow.getByRole('button', { name: '移除' }).click()
    const box = page.locator('.el-message-box').last()
    await expect(box).toContainText(`确认将用户「${nickname}」移出团队？`)
    await box.locator('.el-message-box__btns').getByRole('button', { name: '确认移除' }).click()
    await expectMessage(page, `已移除用户「${nickname}」`)
    await expect(memberPanel.locator('.panel-title')).toContainText('共 1 人')
    await expect(memberPanel.locator('.el-table__row').filter({ hasText: nickname })).toHaveCount(0)

    expect(unexpectedDiagnostics(diag), '团队成员操作不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })
})
