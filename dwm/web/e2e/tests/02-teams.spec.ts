import { test, expect } from './fixtures'
import {
  EXISTING_TEAM_CODE,
  EXISTING_TEAM_NAME,
  expectMessage,
  loginAsAdmin,
  shot,
  tableRow,
  teamCard,
  unexpectedDiagnostics,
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
    const ownerRow = tableRow(page, 'OWNER').first()
    await expect(ownerRow).toBeVisible()
    await expect(ownerRow).toContainText('1')
    await expect(ownerRow).toContainText('admin（我）')
    await expect(ownerRow).toContainText('所有者 OWNER')
    await shot(page, '02-team-detail-members')

    expect(unexpectedDiagnostics(diag), '团队相关页面不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })
})
