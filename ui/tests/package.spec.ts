import { test, expect } from '@playwright/test'
import { attachConsoleCapture, consoleErrors } from './console-capture'

// The release JAR serves the SPA and the API from one origin under the application CSP.
// A CSP violation (for example an inline script) shows up as a console error and fails the test.
test.describe('Release package', () => {
    test('the bundled SPA loads under the CSP and logs in on the same origin', async ({ page }) => {
        const messages = attachConsoleCapture(page)

        await page.goto('/')
        await expect(page).toHaveURL(/\/login$/)
        await page.locator('#login_username').fill('admin')
        await page.locator('#login_password').fill('admin')
        await page.locator('#login_submit').click()
        await expect(page.locator('#app_header_logout')).toBeVisible()

        // A deep link reloaded in the browser reaches the server: it must get index.html back.
        await page.goto('/persons')
        await expect(page).toHaveURL(/\/persons$/)
        await expect(page.locator('#app_header_logout')).toBeVisible()

        expect(consoleErrors(messages), 'no console errors (CSP, failed requests)').toEqual([])
    })

    test('an unknown API path stays a 401 or 404, never the SPA page', async ({ request }) => {
        const response = await request.get('/api/does-not-exist')
        expect([401, 404]).toContain(response.status())
        expect(response.headers()['content-type'] ?? '').not.toContain('text/html')
    })
})
