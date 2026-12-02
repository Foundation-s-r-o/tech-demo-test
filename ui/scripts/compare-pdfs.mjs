#!/usr/bin/env node
// Compares two PDF files: metadata, page sizes, and the text layout (positions, font sizes, text).
// Usage: node scripts/compare-pdfs.mjs <before.pdf> <after.pdf>
// Exit code: 0 = same layout, 1 = layout differs, 2 = usage or read error.
import { spawnSync } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { normalizeLayout, readPdf } from '../tests/helpers/pdfLayout.mjs'

const [beforePath, afterPath] = process.argv.slice(2)
if (!beforePath || !afterPath) {
    console.error('Usage: node scripts/compare-pdfs.mjs <before.pdf> <after.pdf>')
    process.exit(2)
}

let before
let after
try {
    before = await readPdf(fs.readFileSync(beforePath))
    after = await readPdf(fs.readFileSync(afterPath))
} catch (error) {
    console.error(`ERROR: cannot read PDF: ${error.message}`)
    process.exit(2)
}

console.log(`before: ${beforePath} (${fs.statSync(beforePath).size} bytes, PDF ${before.pdfVersion}, ${before.producer})`)
console.log(`after:  ${afterPath} (${fs.statSync(afterPath).size} bytes, PDF ${after.pdfVersion}, ${after.producer})`)

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'compare-pdfs-'))
const beforeLayout = path.join(tmp, 'before.layout.txt')
const afterLayout = path.join(tmp, 'after.layout.txt')
fs.writeFileSync(beforeLayout, normalizeLayout(before.layout))
fs.writeFileSync(afterLayout, normalizeLayout(after.layout))
const diff = spawnSync('diff', ['-u', beforeLayout, afterLayout], { encoding: 'utf8' })
fs.rmSync(tmp, { recursive: true, force: true })

if (diff.status === 0) {
    console.log('Layout: identical.')
    process.exit(0)
}
console.log('Layout differs:')
console.log(diff.stdout)
process.exit(1)
