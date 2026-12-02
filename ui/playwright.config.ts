import type { PlaywrightTestConfig } from '@playwright/test'
import { devices } from '@playwright/test'
import 'dotenv/config'

const config: PlaywrightTestConfig = {
    testDir: './tests',
    testMatch: /test_.*\.spec\.ts/,
    // Own artifact dir per suite — smoke/storybook runs must not wipe E2E
    // screenshots (each Playwright run clears its outputDir on start).
    outputDir: 'test-results/e2e',
    /* Maximum time one test can run for. */
    timeout: 30 * 1000,
    expect: {
        /**
         * Maximum time expect() should wait for the condition to be met.
         */
        timeout: 5000,
    },
    /* Run tests in files in parallel */
    fullyParallel: true,
    /* Fail the build on CI if you accidentally left test.only in the source code. */
    forbidOnly: !!process.env.CI,
    /* Retry on CI only */
    retries: process.env.CI ? 2 : 0,
    /* Tests are self-contained (fresh in-mem H2 per run, data created via UI),
       so they parallelize safely; 2 workers fit the 4-vCPU CI executor. */
    workers: process.env.CI ? 2 : undefined,
    reporter: 'html',
    use: {
        baseURL: 'http://localhost:8080',
        actionTimeout: 0,
        trace: 'on-first-retry',
        // Capture a screenshot for every test — passed and failed alike. They land
        // in test-results/ and are attached to the HTML report (both gitignored).
        screenshot: 'on',
        launchOptions: {
            slowMo: process.env.PLAYWRIGHT_SLOW_MO
                ? parseInt(process.env.PLAYWRIGHT_SLOW_MO)
                : 0,
        },
    },
    webServer: [
        {
            // SMTP sink for mail flows (password reset); the e2e profile sends to port 2525.
            command: 'node tests/helpers/smtpSink.mjs',
            port: 2525,
            reuseExistingServer: false,
            timeout: 30 * 1000,
        },
        {
            command: './mvnw spring-boot:run -Dspring-boot.run.profiles=local,e2e -Dspring-boot.run.arguments=--server.port=8082',
            cwd: '../api',
            url: 'http://localhost:8082/actuator/health',
            reuseExistingServer: false,
            timeout: 180 * 1000,
        },
        {
            command: 'npx webpack serve --mode development --port 8080 --no-client-overlay',
            url: 'http://localhost:8080/bundle.js',
            reuseExistingServer: false,
            timeout: 180 * 1000,
        },
    ],
    projects: [
        {
            name: 'chromium',
            use: {
                ...devices['Desktop Chrome'],
            },
        },
    ],
}

export default config
