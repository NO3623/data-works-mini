import { test as base, expect } from '@playwright/test'

/**
 * 浏览器诊断信息：console error / 未捕获异常 / 失败请求 / API 响应记录。
 * 不 mock 任何接口，仅被动记录真实请求与响应，用于区分测试脚本问题与产品缺陷。
 */
export interface Diagnostics {
  consoleErrors: string[]
  pageErrors: string[]
  failedRequests: { method: string; url: string; status?: number; failure?: string }[]
  apiResponses: { method: string; url: string; status: number }[]
}

export const test = base.extend<{ diag: Diagnostics }>({
  diag: async ({ page }, use, testInfo) => {
    const diag: Diagnostics = { consoleErrors: [], pageErrors: [], failedRequests: [], apiResponses: [] }

    page.on('console', (msg) => {
      if (msg.type() === 'error') diag.consoleErrors.push(msg.text())
    })
    page.on('pageerror', (error) => diag.pageErrors.push(String(error)))
    page.on('requestfailed', (request) => {
      diag.failedRequests.push({
        method: request.method(),
        url: request.url(),
        failure: request.failure()?.errorText,
      })
    })
    page.on('response', (response) => {
      if (response.url().includes('/api/v1/')) {
        diag.apiResponses.push({
          method: response.request().method(),
          url: response.url(),
          status: response.status(),
        })
      }
      if (response.status() >= 500) {
        diag.failedRequests.push({
          method: response.request().method(),
          url: response.url(),
          status: response.status(),
        })
      }
    })

    await use(diag)

    const payload = JSON.stringify(diag, null, 2)
    await testInfo.attach('browser-diagnostics.json', { body: payload, contentType: 'application/json' })
    if (testInfo.status !== testInfo.expectedStatus) {
      // 失败时把诊断直接输出到控制台，便于报告里快速定位
      console.error(`\n[browser-diagnostics] ${testInfo.title}\n${payload}`)
    }
  },
})

export { expect }
