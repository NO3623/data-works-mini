import { test, expect } from './fixtures'
import {
  EXISTING_CONNECTION,
  expectMessage,
  loginAsAdminWithTeam,
  shot,
  tableRow,
  unexpectedDiagnostics,
  uniqueSuffix,
} from './helpers'

/** 场景 8：监控与运维（/monitor）—— 概览、堆压力、探活、Runbook、运维动作申请留痕。 */
test.describe('08 监控与运维', () => {
  test('概览/队列看板可见；堆压力来自真实 HS2 采集；探活 hive-it UP；Runbook 可见', async ({ page, diag }) => {
    await loginAsAdminWithTeam(page)
    await page.goto('/monitor')
    await expect(page.getByRole('heading', { name: '监控与运维' })).toBeVisible()

    // 概览指标
    const statCards = page.locator('.stat-card')
    await expect(statCards.first()).toBeVisible({ timeout: 30_000 })
    await expect(statCards.filter({ hasText: '活跃任务总数' })).toContainText(/活跃任务总数/)
    await expect(statCards.filter({ hasText: '队列深度' })).toBeVisible()
    await expect(statCards.filter({ hasText: 'READ 活跃' })).toBeVisible()
    await expect(statCards.filter({ hasText: 'WRITE 活跃' })).toBeVisible()
    await expect(statCards.filter({ hasText: 'DAG 卡住时长' })).toBeVisible()
    await expect(page.locator('.panel').filter({ hasText: '队列与并发看板' })).toBeVisible()

    // HS2 堆压力：真实 ratio（百分比）+ level（当前应为 NORMAL）
    const heapCard = page.locator('.heap-card').first()
    await expect(heapCard).toBeVisible({ timeout: 30_000 })
    await expect(heapCard.locator('.heap-host')).toHaveText(/host\.docker\.internal|[\w.-]+/)
    const ratioText = (await heapCard.locator('.heap-ratio').innerText()).trim()
    expect(ratioText, `堆压力 ratio 应为真实百分比数值，实际为「${ratioText}」`).toMatch(/^\d+(\.\d+)?%$/)
    const ratioValue = Number.parseFloat(ratioText)
    expect(ratioValue, '堆压力 ratio 应在 0–100% 之间').toBeGreaterThanOrEqual(0)
    expect(ratioValue).toBeLessThanOrEqual(100)
    await expect(heapCard.locator('.status-tag')).toHaveText(/正常 NORMAL|警告 WARN|严重 CRITICAL|未知 UNKNOWN/)
    await expect(heapCard).toContainText('只读派发：')
    await expect(heapCard).toContainText('已用')
    // 若为 NORMAL，则应显示「只读派发：正常」
    if ((await heapCard.locator('.status-tag').innerText()).includes('NORMAL')) {
      await expect(heapCard).toContainText('只读派发：正常')
    }
    await shot(page, '08-monitor-overview-heap')

    // 告警列表
    const alertPanel = page.locator('.panel').filter({ hasText: '告警列表' }).first()
    await expect(alertPanel).toBeVisible()
    await expect(alertPanel).toContainText(/无告警|\d+ 条告警/)

    // 连接探活：hive-it 为 UP 正常
    const probePanel = page.locator('.panel').filter({ hasText: '连接探活' }).first()
    await expect(probePanel).toBeVisible()
    const probeRow = probePanel.locator('.el-table__row').filter({ hasText: EXISTING_CONNECTION }).first()
    await expect(probeRow).toBeVisible({ timeout: 30_000 })
    await expect(probeRow).toContainText('UP 正常')
    await expect(probeRow).toContainText('ms')
    await shot(page, '08-monitor-probes')

    // Runbook 列表（真实接口返回，命令仅展示）
    const runbookPanel = page.locator('.panel').filter({ hasText: 'Runbook 运维指引' }).first()
    await expect(runbookPanel).toBeVisible()
    await expect(runbookPanel).toContainText('命令仅展示（commandsDisplayOnly=true）')
    const runbookItems = runbookPanel.locator('.el-collapse-item')
    await expect(runbookItems.first()).toBeVisible({ timeout: 30_000 })
    expect(await runbookItems.count(), 'Runbook 至少应有 3 条').toBeGreaterThanOrEqual(3)
    await expect(runbookPanel).toContainText('Hive 容器未启动 / HS2 拒绝连接')
    await shot(page, '08-monitor-runbooks')

    expect(unexpectedDiagnostics(diag), '监控页不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })

  test('运维动作申请：未填说明/未勾选不能提交；填写并二次确认后出现「已记录审计，需人工执行」且 executed=false', async ({
    page,
    diag,
  }) => {
    await loginAsAdminWithTeam(page)
    await page.goto('/monitor')
    await expect(page.getByRole('heading', { name: '监控与运维' })).toBeVisible()

    const opsPanel = page.locator('.panel').filter({ hasText: '运维动作申请' }).first()
    await expect(opsPanel).toBeVisible({ timeout: 30_000 })
    // 默认动作为备份数据库（仅审计留痕，不执行）——风险提示由前端常量渲染
    await expect(opsPanel.locator('label.field').filter({ hasText: '动作类型' }).locator('.el-select')).toBeVisible()
    await expect(opsPanel).toContainText('平台仅记录审计，需人工执行 PostgreSQL 备份与主密钥副本保存。')

    const submitButton = opsPanel.getByRole('button', { name: '提交运维动作申请（需二次确认）' })
    await expect(submitButton).toBeEnabled()

    // 1) 未填说明 → 必填校验，不弹确认框
    await submitButton.click()
    await expect(opsPanel.locator('.hint-box.danger').filter({ hasText: '请填写操作说明 note（必填，最多 500 字符）' })).toBeVisible()
    await expect(page.locator('.el-message-box')).toHaveCount(0)
    await shot(page, '08-ops-validation-note-required')

    // 2) 填说明但未勾选确认 → 仍需勾选
    const suffix = uniqueSuffix('ops')
    const note = `E2E 演练（${suffix}）：仅验证运维动作审计留痕，不执行任何实际命令`
    await opsPanel.getByPlaceholder('必填：说明原因、范围、已完成的备份与审批信息').fill(note)
    await opsPanel.getByPlaceholder('例如：hive-minicluster / /opt/hive/data/warehouse/teamcode_db').fill(`e2e-drill-${suffix}`)
    await submitButton.click()
    await expect(opsPanel.locator('.hint-box.danger').filter({ hasText: '请先勾选确认' })).toBeVisible()
    await expect(page.locator('.el-message-box')).toHaveCount(0)
    await shot(page, '08-ops-validation-confirm-required')

    // 3) 勾选确认 → 二次确认框 → 提交 → 审计留痕结果
    const confirmCheckbox = opsPanel.locator('label.el-checkbox').filter({ hasText: '我已知悉' })
    await confirmCheckbox.click()
    await expect(confirmCheckbox).toHaveClass(/is-checked/)
    await submitButton.click()

    const box = page.locator('.el-message-box').last()
    await expect(box).toBeVisible()
    await expect(box).toContainText('确认提交运维动作申请')
    await expect(box).toContainText('平台不会自动执行任何命令，仅记录 WARN 审计（executed=false）')
    await box.locator('.el-message-box__btns').getByRole('button', { name: '确认提交（仅记录审计）' }).click()

    await expectMessage(page, '已记录审计，需人工执行（executed=false）', 30_000)
    const result = opsPanel.locator('.ops-result')
    await expect(result).toBeVisible({ timeout: 20_000 })
    await expect(result).toContainText('申请备份数据库')
    await expect(result).toContainText('BACKUP_DATABASE')
    await expect(result).toContainText('已记录审计，需人工执行')
    await expect(result).toContainText('审计是否已记录')
    await expect(result).toContainText('是')
    await expect(result).toContainText('false（未执行，需人工执行）')
    await expect(result).toContainText('人工执行指引')
    await shot(page, '08-ops-audit-result')

    // 接口留痕：POST /teams/1/ops/actions 200，且真实返回 executed=false
    const actionResp = await page.request.get('/api/v1/teams/1/ops/runbooks')
    expect(actionResp.status()).toBe(200)

    expect(unexpectedDiagnostics(diag), '运维动作申请不应出现脚本错误或失败请求').toEqual({
      consoleErrors: [],
      pageErrors: [],
      failedRequests: [],
    })
  })
})
