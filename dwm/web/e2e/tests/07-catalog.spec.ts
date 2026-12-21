import { test, expect } from './fixtures'
import {
  HIVE_DB,
  HIVE_TABLE,
  expectMessage,
  loginAsAdminWithTeam,
  pickOption,
  shot,
  unexpectedDiagnostics,
} from './helpers'

/** 场景 7：集群数据查询（/catalog）—— 库 / 表 / 列 / 分区 / DDL / 采样。 */
test.describe('07 集群数据查询 Catalog', () => {
  test('选择 hive-it 后可见 smoke_tst_smoke.it_smoke 的列/分区/DDL，并提交采样拿到结果表', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await page.goto('/catalog')
    await expect(page.getByRole('heading', { name: '集群数据查询' })).toBeVisible()

    // 连接下拉（页面内唯一 el-select）
    const connSelect = page.locator('main.content .el-select').first()
    await expect(connSelect).toBeVisible({ timeout: 20_000 })
    await pickOption(page, connSelect, /hive-it/)

    // 左侧数据库列表（仅团队前缀）
    const dbItem = page.locator('.list-item').filter({ hasText: new RegExp(`^${HIVE_DB}$`) }).first()
    await expect(dbItem).toBeVisible({ timeout: 40_000 })
    await dbItem.click()
    await expect(page.locator('.list-item')).toContainText(HIVE_DB)

    // 表列表
    const tableItem = page.locator('.list-item').filter({ hasText: new RegExp(`^${HIVE_TABLE}$`) }).first()
    await expect(tableItem).toBeVisible({ timeout: 30_000 })
    await tableItem.click()
    await expect(page.locator('.detail-title')).toHaveText(`${HIVE_DB}.${HIVE_TABLE}`)
    await shot(page, '07-catalog-table-selected')

    // 列标签页：2 列 id int / name string
    const columnsTab = page.getByRole('tab', { name: /^列（\d+）$/ })
    await expect(columnsTab).toBeVisible()
    await expect(columnsTab).toContainText('列（2）')
    const columnRows = page.locator('.detail-panel .el-table__row')
    await expect(columnRows).toHaveCount(2, { timeout: 30_000 })
    await expect(columnRows.nth(0)).toContainText('id')
    await expect(columnRows.nth(0)).toContainText('int')
    await expect(columnRows.nth(1)).toContainText('name')
    await expect(columnRows.nth(1)).toContainText('string')
    await shot(page, '07-catalog-columns')

    // 分区标签页：该表无分区，应展示明确空态文案
    const partitionsTab = page.getByRole('tab', { name: /^分区（\d+）$/ })
    await expect(partitionsTab).toBeVisible()
    await expect(partitionsTab).toContainText('分区（0）')
    await partitionsTab.click()
    await expect(page.locator('.partition-box')).toBeVisible({ timeout: 20_000 })
    await expect(page.locator('.partition-box')).toContainText('该表没有分区或暂无分区信息')

    // DDL 标签页：展示真实 DDL
    const ddlTab = page.getByRole('tab', { name: 'DDL', exact: true })
    await expect(ddlTab).toBeVisible()
    await ddlTab.click()
    const ddl = page.locator('.detail-panel .ddl-code')
    await expect(ddl).toContainText('CREATE TABLE', { timeout: 30_000 })
    await expect(ddl).toContainText(`smoke_tst_smoke.it_smoke`)
    await expect(ddl).toContainText('`id` int')
    await expect(ddl).toContainText('`name` string')
    await shot(page, '07-catalog-ddl')

    // 采样：提交为 READ 任务，轮询结果表（id=1, name=a）
    const sampleButton = page.getByRole('button', { name: '提交采样' })
    await expect(sampleButton).toBeVisible()
    await expect(sampleButton).toBeEnabled()
    await sampleButton.click()
    await expectMessage(page, /采样已提交为只读任务 #\d+，走共享执行队列/)

    const sampleStatus = page.locator('.sample-status-line')
    await expect(sampleStatus).toBeVisible({ timeout: 20_000 })
    await expect(sampleStatus).toContainText('采样任务')
    await expect(sampleStatus.locator('.status-tag')).toHaveText('成功', { timeout: 120_000 })

    const sampleResult = page.locator('.sample-panel .result-table')
    await expect(sampleResult).toBeVisible({ timeout: 40_000 })
    await expect(sampleResult).toContainText('返回行数：1')
    const sampleRow = sampleResult.locator('.el-table__row').first()
    await expect(sampleRow).toContainText('1')
    await expect(sampleRow).toContainText('a')
    await expect(sampleResult.locator('.el-table__header')).toContainText('it_smoke.id')
    await expect(sampleResult.locator('.el-table__header')).toContainText('it_smoke.name')
    await shot(page, '07-catalog-sample-result')

    expect(unexpectedDiagnostics(diag), 'Catalog 页不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })
})
