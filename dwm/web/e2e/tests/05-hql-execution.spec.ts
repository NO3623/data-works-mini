import { test, expect, type Page } from './fixtures'
import {
  HIVE_DB,
  expectMessage,
  fieldSelect,
  loginAsAdminWithTeam,
  pickOption,
  shot,
  tableRow,
  unexpectedDiagnostics,
  uniqueSuffix,
} from './helpers'

const REPO_LABEL = /Smoke Project \/ smoke_repo/
const CONNECTION_LABEL = 'hive-it'

async function openSqlWithContext(page: Page): Promise<void> {
  await page.goto('/sql')
  await expect(page.getByRole('heading', { name: 'HQL 执行' })).toBeVisible()
  const repoSelect = fieldSelect(page, '代码库')
  await expect(repoSelect).toBeVisible({ timeout: 20_000 })
  await pickOption(page, repoSelect, REPO_LABEL)
  await pickOption(page, fieldSelect(page, '执行连接'), CONNECTION_LABEL)
}

async function submitSql(page: Page, sql: string): Promise<number> {
  await page.locator('.sql-editor textarea').fill(sql)
  await page.getByRole('button', { name: '提交执行' }).click()
  await expect(page).toHaveURL(/\/executions\/\d+$/, { timeout: 60_000 })
  const taskId = Number(new URL(page.url()).pathname.split('/').pop())
  expect(Number.isInteger(taskId) && taskId > 0, '提交执行后应跳转到 /executions/{taskId}').toBe(true)
  return taskId
}

/** 场景 5：HQL 执行主链路（提交 → 执行详情轮询 SUCCESS → 结果表 → 执行历史）。 */
test.describe('05 HQL 执行与结果展示', () => {
  test('提交 SELECT 1 后执行详情轮询至 SUCCESS，结果表出现 1，执行历史可见该任务', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await openSqlWithContext(page)
    await shot(page, '05-sql-page-ready')

    const taskId = await submitSql(page, 'SELECT 1 AS e2e_value')
    await expectMessage(page, /已提交执行任务 #\d+（READ 只读）/)
    await expect(page.getByRole('heading', { name: new RegExp(`执行任务 #${taskId}`) })).toBeVisible()
    await expect(page.locator('.page-title')).toContainText('只读 (READ)')

    // 详情页每 2 秒轮询：最终状态为「成功」（对应后端 SUCCESS）
    await expect(page.locator('.page-title .status-tag')).toHaveText('成功', { timeout: 90_000 })

    // 结果表展示 1（列名 e2e_value，行值 1，返回行数 1）
    const resultTable = page.locator('.result-table')
    await expect(resultTable).toBeVisible({ timeout: 30_000 })
    await expect(resultTable).toContainText('返回行数：1')
    await expect(resultTable.locator('.el-table__header')).toContainText('e2e_value')
    await expect(resultTable.locator('.el-table__row').first()).toContainText('1')
    await expect(page.locator('.hint-box.warn.write-hint')).toHaveCount(0)
    await shot(page, '05-execution-success-result')

    // 真实接口复核（使用浏览器会话 Cookie 直接 GET，不 mock）
    const apiResp = await page.request.get(`/api/v1/teams/1/executions/${taskId}`)
    expect(apiResp.status()).toBe(200)
    const apiBody = (await apiResp.json()) as { code: string; data: { status: string; taskType: string; id: number } }
    expect(apiBody.code).toBe('OK')
    expect(apiBody.data.id).toBe(taskId)
    expect(apiBody.data.status).toBe('SUCCESS')
    expect(apiBody.data.taskType).toBe('READ')
    const resultResp = await page.request.get(`/api/v1/teams/1/executions/${taskId}/result`)
    const resultBody = (await resultResp.json()) as { data: { rowCount: number; rows: unknown[][] } }
    expect(resultBody.data.rowCount).toBe(1)
    expect(JSON.stringify(resultBody.data.rows)).toContain('1')

    // 执行历史页出现该任务
    await page.goto('/executions')
    await expect(page.getByRole('heading', { name: '执行历史' })).toBeVisible()
    const row = tableRow(page, new RegExp(`#${taskId}\\b`)).first()
    await expect(row).toBeVisible({ timeout: 20_000 })
    await expect(row).toContainText('成功')
    await expect(row).toContainText('只读 (READ)')
    await shot(page, '05-executions-history')

    expect(unexpectedDiagnostics(diag), 'HQL 执行流程不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })

  test('写任务文案：既有 WRITE 任务不返回结果集；新增失败 WRITE 任务展示「写入可能不完整，请校验目标表」且不出现「作业可能仍在运行」', async ({
    page,
    diag,
  }) => {
    await loginAsAdminWithTeam(page)

    // 既有 WRITE 任务 #6（INSERT OVERWRITE，SUCCESS）：无结果集 + 无危险文案
    await page.goto('/executions/6')
    await expect(page.getByRole('heading', { name: /执行任务 #6/ })).toBeVisible()
    await expect(page.locator('.page-title')).toContainText('写入 (WRITE)')
    await expect(page.locator('.page-title .status-tag')).toHaveText('成功', { timeout: 30_000 })
    await expect(page.locator('.result-table')).toContainText('写入任务不返回结果集')
    await expect(page.locator('body')).not.toContainText('作业可能仍在运行')
    await shot(page, '05-write-task-existing')

    // 新建一个注定失败的 WRITE 任务：INSERT INTO 不存在的表（唯一后缀，避免影响既有数据）
    const suffix = uniqueSuffix('w')
    const sql = `INSERT INTO ${HIVE_DB}.it_e2e_missing_${suffix} SELECT 1`
    await openSqlWithContext(page)
    await page.locator('.sql-editor textarea').fill(sql)
    // 写类语句识别提示（前端静态提示）
    await expect(page.locator('.hint-box.warn').filter({ hasText: '幂等提示：检测到 INSERT INTO' })).toBeVisible()
    await expect(
      page.locator('.hint-box.info').filter({ hasText: '取消或超时后提示「写入可能不完整，请校验目标表」' }),
    ).toBeVisible()
    await expect(page.locator('body')).not.toContainText('作业可能仍在运行')

    const taskId = await submitSql(page, sql)
    await expectMessage(page, new RegExp(`已提交执行任务 #${taskId}（WRITE 写入）`))
    await expect(page.locator('.page-title')).toContainText('写入 (WRITE)')

    // 等待任务失败（Hive 表不存在，执行失败）
    await expect(page.locator('.page-title .status-tag')).toHaveText('失败', { timeout: 90_000 })
    const writeHint = page.locator('.hint-box.warn.write-hint')
    await expect(writeHint).toBeVisible({ timeout: 20_000 })
    await expect(writeHint).toContainText('写入可能不完整，请校验目标表。')
    await expect(page.locator('body')).not.toContainText('作业可能仍在运行')
    await expect(page.locator('.result-table')).toHaveCount(0)
    await shot(page, '05-write-task-failed-hint')

    // 接口复核：任务确为 WRITE 且 FAILED
    const apiResp = await page.request.get(`/api/v1/teams/1/executions/${taskId}`)
    const apiBody = (await apiResp.json()) as { data: { status: string; taskType: string } }
    expect(apiBody.data.taskType).toBe('WRITE')
    expect(apiBody.data.status).toBe('FAILED')

    expect(unexpectedDiagnostics(diag, { console: [/status of 400/], statuses: [400] }), '写任务文案检查不应出现脚本错误或 5xx').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })

  test('取消自身新提交的只读任务：确认框文案 + 状态变为「已取消」', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await openSqlWithContext(page)

    // 用一个必然经过 MapReduce 的只读聚合（10 路 cross join，1 行表，代价很小但耗时可感知）留出取消窗口
    const sql =
      'SELECT count(*) AS cnt FROM smoke_tst_smoke.it_smoke a ' +
      'CROSS JOIN smoke_tst_smoke.it_smoke b CROSS JOIN smoke_tst_smoke.it_smoke c ' +
      'CROSS JOIN smoke_tst_smoke.it_smoke d CROSS JOIN smoke_tst_smoke.it_smoke e ' +
      'CROSS JOIN smoke_tst_smoke.it_smoke f CROSS JOIN smoke_tst_smoke.it_smoke g ' +
      'CROSS JOIN smoke_tst_smoke.it_smoke h CROSS JOIN smoke_tst_smoke.it_smoke i ' +
      'CROSS JOIN smoke_tst_smoke.it_smoke j'

    const taskId = await submitSql(page, sql)
    await expect(page.locator('.page-title')).toContainText('只读 (READ)')

    const cancelButton = page.getByRole('button', { name: '取消任务' })
    await expect(cancelButton).toBeVisible({ timeout: 15_000 })
    await cancelButton.click()
    const box = page.locator('.el-message-box').last()
    await expect(box).toContainText(`确认取消任务 #${taskId}？`)
    await expect(box).toContainText('排队中的任务会被直接取消；运行中的任务会请求中断当前查询')
    await box.locator('.el-message-box__btns').getByRole('button', { name: '确认取消' }).click()

    // 取消成功后状态标签为「已取消」（若后台异步中断，最多等 90 秒）
    await expect(page.locator('.page-title .status-tag')).toHaveText('已取消', { timeout: 90_000 })
    await shot(page, '05-read-task-cancelled')

    const apiResp = await page.request.get(`/api/v1/teams/1/executions/${taskId}`)
    const apiBody = (await apiResp.json()) as { data: { status: string } }
    expect(apiBody.data.status).toBe('CANCELLED')

    expect(unexpectedDiagnostics(diag, { console: [/status of 409/], statuses: [409] }), '取消只读任务不应出现脚本错误或 5xx').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })
})
