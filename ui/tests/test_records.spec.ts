import { expect, Page, test } from '@playwright/test'
import { BASE_URL } from './vars'
import { CLERK_CREDENTIALS, login } from './helpers/auth'
import { createPersonViaUi } from './helpers/registry'

const entryNo = () => String(Math.floor(Math.random() * 1_000_000))

/** Reads the record ID from the success message ("<label>: <id>"). */
async function createdRecordId(page: Page, selector: string): Promise<string> {
    await expect(page.locator(selector)).toBeVisible()
    const text = await page.locator(selector).innerText()
    return text.substring(text.lastIndexOf(':') + 1).trim()
}

/**
 * Vital-records E2E: a clerk registers a birth for their own office (2957) and is blocked
 * from registering for another office (server-side office scoping, T8). The clerk also registers
 * a marriage and dissolves it, and registers a death and adds its medical part.
 */
test.describe('Vital records', () => {
    test('clerk registers a birth for their own office', async ({ page }) => {
        await login(page, CLERK_CREDENTIALS)
        const child = await createPersonViaUi(page, 'Dieta')

        await page.goto(BASE_URL + '/records/births')
        await page.locator('#BirthForm_officeCode').fill('2957')
        await page.locator('#BirthForm_entryNo').fill(entryNo())
        await page.locator('#BirthForm_childUid').fill(child)
        await page.locator('#BirthForm_dateOfBirth').fill('2024-05-01')
        await page.getByRole('button', { name: 'Uložiť' }).click()

        await expect(page.locator('#birth_created')).toBeVisible()
    })

    test('clerk cannot register a birth for another office', async ({ page }) => {
        await login(page, CLERK_CREDENTIALS)
        const child = await createPersonViaUi(page, 'Dieta')

        await page.goto(BASE_URL + '/records/births')
        await page.locator('#BirthForm_officeCode').fill('2958')
        await page.locator('#BirthForm_entryNo').fill(entryNo())
        await page.locator('#BirthForm_childUid').fill(child)
        await page.locator('#BirthForm_dateOfBirth').fill('2024-05-01')
        await page.getByRole('button', { name: 'Uložiť' }).click()

        await expect(page.locator('#error_dialog_msg')).toBeVisible()
    })

    test('clerk registers a marriage and dissolves it', async ({ page }) => {
        await login(page, CLERK_CREDENTIALS)
        const spouse1 = await createPersonViaUi(page, 'Manzel')
        const spouse2 = await createPersonViaUi(page, 'Manzelka')

        await page.goto(BASE_URL + '/records/marriages')
        await page.locator('#MarriageForm_officeCode').fill('2957')
        await page.locator('#MarriageForm_entryNo').fill(entryNo())
        await page.locator('#MarriageForm_spouse1Uid').fill(spouse1)
        await page.locator('#MarriageForm_spouse2Uid').fill(spouse2)
        await page.locator('#MarriageForm_marriageDate').fill('2015-06-01')
        await page.getByRole('button', { name: 'Uložiť' }).click()
        const recordId = await createdRecordId(page, '#marriage_created')

        await page.locator('#marriage_dissolve_id').fill(recordId)
        // The page shows no confirmation, so the server response is the evidence.
        const response = page.waitForResponse((r) => r.url().endsWith(`/api/marriages/${recordId}/dissolutions`))
        await page.locator('#marriage_dissolve').click()
        expect((await response).status()).toBe(201)
    })

    test('clerk registers a death and adds the medical part', async ({ page }) => {
        await login(page, CLERK_CREDENTIALS)
        const person = await createPersonViaUi(page, 'Zosnuly')

        await page.goto(BASE_URL + '/records/deaths')
        await page.locator('#DeathForm_officeCode').fill('2957')
        await page.locator('#DeathForm_entryNo').fill(entryNo())
        await page.locator('#DeathForm_personUid').fill(person)
        await page.locator('#DeathForm_dateOfDeath').fill('2022-03-03')
        await page.getByRole('button', { name: 'Uložiť' }).click()
        const recordId = await createdRecordId(page, '#death_created')

        await page.locator('#death_medical_id').fill(recordId)
        await page.locator('#death_medical_cause').fill('I21')
        // The page shows no confirmation, so the server response is the evidence.
        const response = page.waitForResponse((r) => r.url().endsWith(`/api/deaths/${recordId}/medical`))
        await page.locator('#death_medical_save').click()
        expect((await response).status()).toBe(200)
    })
})
