import { defineConfig, devices } from '@playwright/test'

/**
 * dwm 平台浏览器 E2E 配置。
 *
 * - 直接访问已运行的站点（默认 http://127.0.0.1:8080），不启动任何 dev server，不 mock 任何 API。
 * - 串行执行（workers=1）：所有用例共享同一套真实 Hive / PostgreSQL 与共享执行队列，串行可避免互相干扰与队列竞争。
 * - retries=0：失败即失败，保留证据用于区分「测试脚本问题」与「产品缺陷」。
 */
export default defineConfig({
  testDir: './tests',
  testMatch: /.*\.spec\.ts$/,
  timeout: 180_000,
  expect: { timeout: 15_000 },
  fullyParallel: false,
  workers: 1,
  retries: 0,
  forbidOnly: false,
  reporter: [
    ['list'],
    ['html', { outputFolder: 'playwright-report', open: 'never' }],
    ['json', { outputFile: 'test-results/results.json' }],
  ],
  outputDir: 'test-results/artifacts',
  use: {
    baseURL: process.env.E2E_BASE_URL || 'http://127.0.0.1:8080',
    headless: true,
    viewport: { width: 1440, height: 980 },
    actionTimeout: 20_000,
    navigationTimeout: 45_000,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'off',
    locale: 'zh-CN',
    timezoneId: 'Asia/Shanghai',
    ignoreHTTPSErrors: true,
  },
  projects: [
    {
      name: 'chromium-headless',
      use: { ...devices['Desktop Chrome'], headless: true },
    },
  ],
})
