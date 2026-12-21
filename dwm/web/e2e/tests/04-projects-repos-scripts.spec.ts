import { test, expect } from './fixtures'
import {
  EXISTING_PROJECT_CODE,
  EXISTING_REPO_NAME,
  EXISTING_SCRIPT_NAME,
  expectMessage,
  loginAsAdminWithTeam,
  pickOption,
  shot,
  tableRow,
  unexpectedDiagnostics,
  uniqueSuffix,
} from './helpers'

/**
 * 场景 4：既有项目/代码库/脚本可见；新建带唯一后缀的项目 + 代码库 + 脚本，并保存版本 v2。
 */
test.describe('04 项目 / 代码库 / HQL 脚本', () => {
  test('既有 smoke_proj / smoke_repo / it_select1 可见；新建项目+代码库+脚本并保存新版本', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await expect(page.getByRole('heading', { name: '项目', exact: true })).toBeVisible()

    // ---- 既有项目 smoke_proj ----
    const projectRow = tableRow(page, EXISTING_PROJECT_CODE).first()
    await expect(projectRow).toBeVisible({ timeout: 20_000 })
    await expect(projectRow).toContainText('Smoke Project')
    await shot(page, '04-projects-list')
    await projectRow.getByRole('button', { name: '进入项目' }).click()
    await expect(page).toHaveURL(/\/projects\/\d+$/)
    await expect(page.locator('.page-title')).toContainText('Smoke Project')
    await expect(page.locator('.page-title')).toContainText(EXISTING_PROJECT_CODE)

    // ---- 既有代码库 smoke_repo 与脚本 it_select1 ----
    await page.goto('/repositories')
    await expect(page.getByRole('heading', { name: '代码库', exact: true })).toBeVisible()
    const repoRow = tableRow(page, EXISTING_REPO_NAME).first()
    await expect(repoRow).toBeVisible({ timeout: 20_000 })
    await expect(repoRow).toContainText('Smoke Project')
    await expect(repoRow).toContainText('hive-it')
    await shot(page, '04-repositories-list')
    await repoRow.getByRole('button', { name: '打开' }).click()
    await expect(page).toHaveURL(/\/repositories\/1$/)
    await expect(page.locator('.page-title')).toContainText(EXISTING_REPO_NAME)

    const scriptItem = page.locator('.script-item').filter({ hasText: EXISTING_SCRIPT_NAME })
    await expect(scriptItem).toBeVisible({ timeout: 20_000 })
    await scriptItem.click()
    await expect(page.locator('.script-main .script-sub')).toContainText('当前版本 v2')
    await expect(page.locator('.script-main .sql-editor textarea')).toHaveValue(/SELECT/i)
    await shot(page, '04-existing-script-v2')

    // ---- 新建项目（唯一后缀） ----
    const suffix = uniqueSuffix('p')
    const projectCode = `e2e_${suffix}`
    const projectName = `E2E 项目 ${suffix}`
    const repoName = `e2e_repo_${suffix}`
    const scriptName = `it_e2e_${suffix}`
    const scriptV1 = 'SELECT 1 AS v1_value;\n'

    await page.goto('/projects')
    await page.getByRole('button', { name: '新建项目' }).click()
    let dialog = page.locator('.el-dialog:visible').last()
    await expect(dialog).toBeVisible()
    await dialog.getByPlaceholder('小写字母开头，如 sales_report').fill(projectCode)
    await dialog.getByPlaceholder('例如：销售报表').fill(projectName)
    await dialog.getByRole('button', { name: '创建', exact: true }).click()
    await expectMessage(page, '项目已创建')
    await expect(page).toHaveURL(/\/projects\/\d+$/)
    await expect(page.locator('.page-title')).toContainText(projectName)
    await expect(page.locator('.page-title')).toContainText(projectCode)
    await shot(page, '04-new-project-created')

    // ---- 在项目下新建代码库 ----
    await page.getByRole('tab', { name: '代码库', exact: true }).click()
    await page.getByRole('button', { name: '新建代码库' }).click()
    dialog = page.locator('.el-dialog:visible').last()
    await expect(dialog).toBeVisible()
    await dialog.getByPlaceholder('例如：销售日报代码库').fill(repoName)
    await pickOption(page, dialog.locator('label.field').filter({ hasText: '默认连接' }).locator('.el-select'), 'hive-it')
    await dialog.getByRole('button', { name: '创建并打开' }).click()
    await expectMessage(page, '代码库已创建')
    await expect(page).toHaveURL(/\/repositories\/\d+$/)
    await expect(page.locator('.page-title')).toContainText(repoName)
    const repoId = Number(new URL(page.url()).pathname.split('/').pop())
    expect(Number.isInteger(repoId) && repoId > 0, '新建代码库应跳转到 /repositories/{id}').toBe(true)

    // ---- 新建 HQL 脚本（初始内容为 v1） ----
    await page.getByRole('button', { name: '新建脚本' }).click()
    dialog = page.locator('.el-dialog:visible').last()
    await expect(dialog).toBeVisible()
    await dialog.getByPlaceholder('例如：sales_daily_insert').fill(scriptName)
    await dialog.locator('.sql-editor textarea').fill(scriptV1)
    await dialog.getByRole('button', { name: '创建脚本' }).click()
    await expectMessage(page, 'HQL 脚本已创建（初始内容为 v1）')
    await expect(page.locator('.script-item').filter({ hasText: scriptName })).toBeVisible()
    await expect(page.locator('.script-main .script-title')).toHaveText(scriptName)
    await expect(page.locator('.script-main .script-sub')).toContainText('当前版本 v1')
    await shot(page, '04-new-script-v1')

    // 新建脚本后组件会连续加载两次编辑器内容（loadScripts 内 selectScript + 显式 selectScript），
    // 必须等两次 GET /scripts/{id}/versions/{v} 都落地、loading 遮罩消失后再编辑，否则会被后一次加载覆盖。
    await expect
      .poll(() => diag.apiResponses.filter((r) => /\/scripts\/\d+\/versions\/\d+$/.test(r.url)).length, {
        message: '等待新建脚本后的版本内容接口调用',
        timeout: 20_000,
      })
      .toBeGreaterThanOrEqual(2)
    await expect(page.locator('.script-main .el-loading-mask')).toHaveCount(0, { timeout: 20_000 })
    await page.waitForTimeout(400)

    // ---- 修改内容并保存为新版本 v2 ----
    const editor = page.locator('.script-main .sql-editor textarea')
    await expect(editor).toHaveValue(/SELECT 1 AS v1_value/)
    const scriptV2 = 'SELECT 1 AS v2_value;\n-- saved by e2e\n'
    await editor.fill(scriptV2)
    await expect(editor).toHaveValue('SELECT 1 AS v2_value;\n-- saved by e2e\n')
    const saveBtn = page.getByRole('button', { name: '保存为新版本' })
    await expect(saveBtn).toBeEnabled()
    await saveBtn.click()
    await expectMessage(page, '已保存为版本 v2')
    await expect(page.locator('.script-main .script-sub')).toContainText('当前版本 v2')
    await expect(page.locator('.script-main .script-sub')).not.toContainText('有未保存的修改')
    await shot(page, '04-new-script-v2-saved')

    // 版本内容查看区域应能展示 v2 内容
    await expect(page.locator('.version-code')).toContainText('v2_value')

    expect(unexpectedDiagnostics(diag), '项目/代码库/脚本流程不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })
})
