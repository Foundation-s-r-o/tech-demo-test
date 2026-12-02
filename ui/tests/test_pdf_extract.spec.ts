import fs from 'node:fs'
import path from 'node:path'
import { test, expect } from '@playwright/test'
import { login } from './helpers/auth'
import { createPersonViaUi } from './helpers/registry'
import { normalizeLayout, readPdf } from './helpers/pdfLayout.mjs'

// Golden text layout of the person extract. A change in the PDF output fails this test.
// Review the change as described in CLAUDE.md ("PDF output"), then update the golden file with
// UPDATE_PDF_GOLDEN=1 npx playwright test test_pdf_extract
const GOLDEN = path.join(__dirname, 'golden', 'person-extract.layout.txt')

test('person extract PDF matches the golden layout', async ({ page }, testInfo) => {
    await login(page)
    const uid = await createPersonViaUi(page, 'Pdfova')

    const response = await page.request.get(`http://localhost:8082/api/persons/${uid}/pdf`, {
        headers: { 'X-Access-Purpose': 'e2e-pdf-extract' },
    })
    expect(response.status()).toBe(200)
    expect(response.headers()['content-type']).toContain('application/pdf')
    const bytes = await response.body()

    // Keep the PDF for a manual before/after comparison (scripts/compare-pdfs.mjs).
    const pdfPath = testInfo.outputPath('person-extract.pdf')
    fs.writeFileSync(pdfPath, bytes)
    await testInfo.attach('person-extract.pdf', { path: pdfPath, contentType: 'application/pdf' })

    const { layout } = await readPdf(bytes)
    const actual = normalizeLayout(layout)
    await testInfo.attach('person-extract.layout.txt', { body: actual, contentType: 'text/plain' })

    if (process.env.UPDATE_PDF_GOLDEN) {
        fs.mkdirSync(path.dirname(GOLDEN), { recursive: true })
        fs.writeFileSync(GOLDEN, actual)
    }
    expect(actual, 'PDF output changed: follow CLAUDE.md "PDF output"').toBe(fs.readFileSync(GOLDEN, 'utf8'))
})
