import { test, expect } from './fixtures'
import {
  EXISTING_CONNECTION,
  apiCalls,
  expectMessage,
  loginAsAdminWithTeam,
  shot,
  tableRow,
  unexpectedDiagnostics,
} from './helpers'

/** 场景 3：连接列表展示 hive-it、不回显密码；测试连接命中真实 Hive 探活。 */
test.describe('03 连接管理与真实 Hive 探活', () => {
  test('展示 hive-it 且不回显密码；点击「测试」返回 UP 并出现成功提示', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await page.goto('/connections')
    await expect(page.getByRole('heading', { name: '连接管理' })).toBeVisible()

    const row = tableRow(page, EXISTING_CONNECTION).first()
    await expect(row).toBeVisible({ timeout: 20_000 })
    await expect(row).toContainText('jdbc:hive2://host.docker.internal:10000/default')
    await expect(row).toContainText('hive')
    // 密码列只显示「已设置」标签，不回显明文
    await expect(row).toContainText('已设置')
    await shot(page, '03-connections-list')

    // 打开编辑弹窗：密码框应为空且提示留空保持原密码
    await row.getByRole('button', { name: '编辑', exact: true }).click()
    const dialog = page.locator('.el-dialog:visible').last()
    await expect(dialog).toBeVisible()
    await expect(dialog).toContainText('密码只写不回显')
    const passwordInput = dialog.locator('input[type="password"]')
    await expect(passwordInput).toHaveValue('')
    await dialog.getByRole('button', { name: '取消', exact: true }).click()
    await expect(dialog).toBeHidden()

    // 真实 Hive 探活：点击行内「测试」
    await row.getByRole('button', { name: '测试', exact: true }).click()
    await expectMessage(page, `连接「${EXISTING_CONNECTION}」测试通过（UP）`, 60_000)
    await expect(row).toContainText('UP：连接可达', { timeout: 20_000 })
    await expect(row).not.toContainText('DOWN')
    await shot(page, '03-connections-test-up')

    // 接口留痕：POST /teams/1/connections/1/test 返回 200
    const calls = apiCalls(diag, /\/teams\/\d+\/connections\/\d+\/test$/)
    expect(calls.length, '应至少调用一次真实连接测试接口').toBeGreaterThan(0)
    expect(calls.every((call) => call.method === 'POST' && call.status === 200), `连接测试响应异常: ${JSON.stringify(calls)}`).toBe(
      true,
    )

    expect(unexpectedDiagnostics(diag), '连接页不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })
})
