// Text layout of a PDF: page count, page sizes, and every text run with its position and font size.
// The E2E golden test and scripts/compare-pdfs.mjs both use it, so they compare the same view.
// Plain ESM (not TypeScript), so that the Node CLI can import it without a build step.
import { getDocument } from 'pdfjs-dist/legacy/build/pdf.mjs'

const round = (value) => Math.round(value)

/**
 * @param {Uint8Array} bytes PDF file content
 * @returns {Promise<{ layout: string, producer: string, pdfVersion: string }>}
 */
export async function readPdf(bytes) {
    const loadingTask = getDocument({ data: new Uint8Array(bytes), verbosity: 0 })
    const doc = await loadingTask.promise
    const lines = [`pages: ${doc.numPages}`]
    for (let pageNumber = 1; pageNumber <= doc.numPages; pageNumber++) {
        const page = await doc.getPage(pageNumber)
        const [x0, y0, x1, y1] = page.view
        lines.push(`page ${pageNumber}: ${round(x1 - x0)}x${round(y1 - y0)}`)
        const content = await page.getTextContent()
        for (const item of content.items) {
            if (!('str' in item) || item.str.trim() === '') {
                continue
            }
            const [a, b, , , x, y] = item.transform
            lines.push(`  ${round(x)},${round(y)} size=${round(Math.hypot(a, b))} ${JSON.stringify(item.str)}`)
        }
    }
    const { info } = await doc.getMetadata()
    await loadingTask.destroy()
    return {
        layout: lines.join('\n') + '\n',
        producer: String(info?.Producer ?? ''),
        pdfVersion: String(info?.PDFFormatVersion ?? ''),
    }
}

/**
 * Replaces values that differ on every run (the generated person UID) with placeholders.
 * @param {string} layout
 * @returns {string}
 */
export function normalizeLayout(layout) {
    return layout.replace(/P-[0-9A-Z]{5}-[0-9A-Z]{5}-[0-9A-Z]/g, 'P-<uid>')
}
