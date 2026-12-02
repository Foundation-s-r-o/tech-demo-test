import { test, expect, Page } from '@playwright/test'
import { login } from './helpers/auth'
import { waitForMail } from './helpers/mailSink'

// One account (seeded "pwreset") is changed by this file, so its tests run in order.
test.describe.configure({ mode: 'serial' })

const EMAIL = 'pwreset@example.org'
const NEW_PASSWORD = 'Zelena-Lavica-2026'
let resetLink = ''

async function requestLink(page: Page): Promise<string> {
    const since = Date.now()
    await page.goto('/login')
    await page.locator('#login_forgot_link').click()
    await page.locator('#forgot_email').fill(EMAIL)
    await page.locator('#forgot_submit').click()
    await expect(page.locator('#forgot_sent')).toBeVisible()
    const mail = await waitForMail(EMAIL, since)
    const link = mail.match(/https?:\/\/\S+#token=[A-Za-z0-9_-]+/)
    expect(link, 'the mail contains the reset link').not.toBeNull()
    return link![0]
}

test.describe('Password reset', () => {
    test('a user resets the password through the mailed link', async ({ page }) => {
        resetLink = await requestLink(page)
        await page.goto(resetLink)
        await expect(page).toHaveURL(/\/reset-password$/) // the token leaves the address bar

        await page.locator('#reset_password').fill('kratke')
        await page.locator('#reset_password_confirm').fill('kratke')
        await page.locator('#reset_submit').click()
        await expect(page.locator('#reset_error')).toContainText('kratšie ako 12 znakov')

        await page.locator('#reset_password').fill(NEW_PASSWORD)
        await page.locator('#reset_password_confirm').fill(NEW_PASSWORD)
        await page.locator('#reset_submit').click()
        await expect(page.locator('#reset_done')).toBeVisible()

        // login() waits until the header shows the full name of the account
        await login(page, { username: 'pwreset', password: NEW_PASSWORD, fullName: 'Reset Demo' })
    })

    test('a used link is rejected like an expired one', async ({ page }) => {
        expect(resetLink, 'the previous test produced a link').not.toBe('')
        await page.goto(resetLink)
        await page.locator('#reset_password').fill('Iny-Bezpecny-2027')
        await page.locator('#reset_password_confirm').fill('Iny-Bezpecny-2027')
        await page.locator('#reset_submit').click()
        await expect(page.locator('#reset_error')).toContainText('neplatný alebo mu uplynula platnosť')
    })

    test('the reset page without a token shows the invalid-link message', async ({ page }) => {
        await page.goto('/reset-password')
        await expect(page.locator('#reset_error')).toBeVisible()
        await expect(page.locator('#reset_password')).toHaveCount(0)
    })
})
