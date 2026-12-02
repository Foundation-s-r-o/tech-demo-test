import type { PlaywrightTestConfig } from '@playwright/test'
import { devices } from '@playwright/test'

/**
 * Smoke test of the release package (TASKS.md task 56): starts the bundled JAR (API + SPA on one
 * origin, Maven profile bundle-ui) on port 8092 and runs tests/package.spec.ts against it.
 * Build first: cd ui && APP_API_SERVER_URL=/ npm run build && cd ../api && ./mvnw -Pbundle-ui -DskipTests package
 */
const config: PlaywrightTestConfig = {
    testDir: './tests',
    testMatch: /package\.spec\.ts/,
    outputDir: 'test-results/package',
    timeout: 60 * 1000,
    expect: { timeout: 15 * 1000 },
    forbidOnly: !!process.env.CI,
    reporter: [['list'], ['html', { outputFolder: 'playwright-report-package', open: 'never' }]],
    use: {
        baseURL: 'http://localhost:8092',
        trace: 'retain-on-failure',
        screenshot: 'on',
    },
    projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
    webServer: {
        command: 'sh -c "java -jar ../api/target/tech-demo-*.jar --spring.profiles.active=local,e2e --server.port=8092"',
        url: 'http://localhost:8092/actuator/health',
        reuseExistingServer: false,
        timeout: 180 * 1000,
    },
}

export default config
