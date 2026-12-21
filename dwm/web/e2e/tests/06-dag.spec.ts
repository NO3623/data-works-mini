import { test, expect, type Page } from './fixtures'
import {
  EXISTING_DAG_NAME,
  EXISTING_DAG_RUN_ID,
  apiCalls,
  expectMessage,
  loginAsAdminWithTeam,
  pickOption,
  shot,
  tableRow,
  unexpectedDiagnostics,
} from './helpers'

const SCHEDULE_TEXT = /cron|调度周期|定时触发|周期调度|定时调度/i

/** DAG 页面不允许出现任何 cron / 调度周期 / 定时触发类文案（当前仅支持手动触发）。 */
async function expectNoScheduleText(page: Page, where: string): Promise<void> {
  const body = await page.locator('body').innerText()
  expect(SCHEDULE_TEXT.test(body), `${where} 不应出现 cron/调度/定时触发文案，实际命中: ${body.match(SCHEDULE_TEXT)?.[0]}`).toBe(false)
}

async function openDagDefinitionsWithSmokeRepo(page: Page): Promise<void> {
  await page.goto('/dags')
  await expect(page.getByRole('heading', { name: '作业 DAG 定义' })).toBeVisible()
  const repoSelect = page.locator('.panel .el-select').first()
  await expect(repoSelect).toBeVisible({ timeout: 20_000 })
  await pickOption(page, repoSelect, /Smoke Project \/ smoke_repo/)
  await expect(tableRow(page, EXISTING_DAG_NAME).first()).toBeVisible({ timeout: 20_000 })
}

/** 场景 6：作业 DAG 定义可见、既有运行详情（拓扑图/时间线）、触发新运行至 SUCCESS。 */
test.describe('06 作业 DAG 与 DAG 运行', () => {
  test('既有 it_smoke_dag 可见；runId=3 详情渲染拓扑图与时间线；无 cron/调度文案', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await openDagDefinitionsWithSmokeRepo(page)

    const dagRow = tableRow(page, EXISTING_DAG_NAME).first()
    await expect(dagRow).toContainText('启用')
    await expect(dagRow).toContainText('失败即停止（STOP_ON_FAILURE）')
    await expect(dagRow).toContainText('2 / 1') // 2 节点 / 1 依赖
    await expect(dagRow).toContainText('node1')
    await expect(dagRow).toContainText('node2')
    await expectNoScheduleText(page, '/dags')
    await shot(page, '06-dag-definitions')

    await page.goto(`/dag-runs/${EXISTING_DAG_RUN_ID}`)
    await expect(page.getByRole('heading', { name: new RegExp(`DAG 运行 #${EXISTING_DAG_RUN_ID}`) })).toBeVisible()
    await expect(page.locator('.page-title .status-tag')).toHaveText('成功', { timeout: 30_000 })

    // 拓扑图：SVG 渲染 2 个节点 + 依赖边 + 状态着色文案 + 图例
    const graph = page.locator('svg.dag-graph')
    await expect(graph).toBeVisible({ timeout: 20_000 })
    await expect(page.locator('.node-group')).toHaveCount(2)
    await expect(graph).toContainText('node1')
    await expect(graph).toContainText('node2')
    await expect(graph).toContainText('成功')
    await expect(page.locator('.edges path')).not.toHaveCount(0)
    await expect(page.locator('.dag-legend')).toContainText('待执行')
    await expect(page.locator('.dag-legend')).toContainText('成功')
    await expect(page.locator('.dag-legend')).toContainText('已取消')

    // 时间线：2 个节点行 + 时间范围/刻度
    await expect(page.locator('.timeline-range')).toContainText('时间范围')
    await expect(page.locator('.timeline-row')).toHaveCount(2)
    await expect(page.locator('.timeline-row').first()).toContainText('node1')
    await expect(page.locator('.timeline-row').first()).toContainText('成功')
    await expect(page.locator('.timeline-row').nth(1)).toContainText('node2')

    // 节点运行列表
    const nodeTable = page.locator('.panel').filter({ hasText: '节点运行列表' })
    await expect(nodeTable).toContainText('共 2 个节点')
    await expect(nodeTable.locator('.el-table__row')).toHaveCount(2)

    // 真实接口留痕：graph / timeline 均 200
    const calls = apiCalls(diag, new RegExp(`/dag-runs/${EXISTING_DAG_RUN_ID}/(graph|timeline)$`))
    expect(calls.filter((c) => c.status === 200).length, `graph/timeline 接口调用: ${JSON.stringify(calls)}`).toBeGreaterThanOrEqual(2)

    await expectNoScheduleText(page, `/dag-runs/${EXISTING_DAG_RUN_ID}`)
    await shot(page, '06-dag-run-3-detail')

    expect(unexpectedDiagnostics(diag), 'DAG 详情页不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })

  test('触发一次新的 DAG 运行：轮询至 SUCCESS，拓扑图/时间线渲染，运行列表可见新运行', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await openDagDefinitionsWithSmokeRepo(page)

    const dagRow = tableRow(page, EXISTING_DAG_NAME).first()
    await dagRow.getByRole('button', { name: '触发运行', exact: true }).click()
    const box = page.locator('.el-message-box').last()
    await expect(box).toContainText(`确认触发作业 DAG「${EXISTING_DAG_NAME}」`)
    await expect(box).toContainText('同一 DAG 同时只允许一个活跃运行')
    await box.locator('.el-message-box__btns').getByRole('button', { name: '触发运行', exact: true }).click()

    await expectMessage(page, /已触发运行 #\d+/)
    await expect(page).toHaveURL(/\/dag-runs\/\d+$/, { timeout: 30_000 })
    const newRunId = Number(new URL(page.url()).pathname.split('/').pop())
    expect(newRunId, `新运行 ID 应大于既有运行 ${EXISTING_DAG_RUN_ID}`).toBeGreaterThan(EXISTING_DAG_RUN_ID)

    // 轮询至 SUCCESS（页面每 2 秒自动刷新）
    await expect(page.locator('.page-title .status-tag')).toHaveText('成功', { timeout: 150_000 })

    // 拓扑图 + 时间线渲染
    const graph = page.locator('svg.dag-graph')
    await expect(graph).toBeVisible({ timeout: 20_000 })
    await expect(page.locator('.node-group')).toHaveCount(2)
    await expect(graph).toContainText('node1')
    await expect(graph).toContainText('node2')
    await expect(graph).toContainText('成功')
    await expect(page.locator('.edges path')).not.toHaveCount(0)
    await expect(page.locator('.timeline-row')).toHaveCount(2)
    await expect(page.locator('.timeline-row').first()).toContainText('node1')
    await expect(page.locator('.timeline-row').nth(1)).toContainText('node2')
    await expect(page.locator('.timeline-row').nth(1)).toContainText('成功')

    const graphCalls = apiCalls(diag, new RegExp(`/dag-runs/${newRunId}/(graph|timeline)$`))
    expect(
      graphCalls.filter((c) => c.status === 200).length,
      `新运行 graph/timeline 接口调用: ${JSON.stringify(graphCalls)}`,
    ).toBeGreaterThanOrEqual(2)

    // 接口复核
    const runResp = await page.request.get(`/api/v1/teams/1/dag-runs/${newRunId}`)
    const runBody = (await runResp.json()) as { data: { run: { status: string }; nodes: { status: string; taskId: number }[] } }
    expect(runBody.data.run.status).toBe('SUCCESS')
    expect(runBody.data.nodes.length).toBe(2)
    expect(runBody.data.nodes.every((n) => n.status === 'SUCCESS' && n.taskId > 0)).toBe(true)

    await expectNoScheduleText(page, `/dag-runs/${newRunId}`)
    await shot(page, `06-dag-run-${newRunId}-success`)

    // /dag-runs 列表可见新运行
    await page.goto('/dag-runs')
    await expect(page.getByRole('heading', { name: 'DAG 运行', exact: true })).toBeVisible()
    const runRow = tableRow(page, new RegExp(`#${newRunId}\\b`)).first()
    await expect(runRow).toBeVisible({ timeout: 20_000 })
    await expect(runRow).toContainText('成功')
    await expect(runRow).toContainText(`DAG #1`)
    await expectNoScheduleText(page, '/dag-runs')
    await shot(page, '06-dag-runs-list')

    expect(unexpectedDiagnostics(diag), 'DAG 触发运行不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })
})
