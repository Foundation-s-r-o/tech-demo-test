import fs from 'node:fs'
import path from 'node:path'

const MAIL_DIR = path.resolve(__dirname, '..', '..', 'test-results', 'mail-sink')

/** Decodes a quoted-printable body: soft line breaks and =XX escapes (UTF-8). */
function decodeQuotedPrintable(body: string): string {
    const bytes = body
        .replace(/=\r?\n/g, '')
        .replace(/=([0-9A-F]{2})/gi, (_, hex: string) => String.fromCharCode(parseInt(hex, 16)))
    return Buffer.from(bytes, 'latin1').toString('utf8')
}

/** Waits for a mail to the recipient that arrived after `since`, and returns its decoded text. */
export async function waitForMail(recipient: string, since: number, timeoutMs = 15000): Promise<string> {
    const deadline = Date.now() + timeoutMs
    while (Date.now() < deadline) {
        const files = fs.existsSync(MAIL_DIR) ? fs.readdirSync(MAIL_DIR).sort() : []
        for (const file of files) {
            if (Number(file.split('-')[0]) < since) {
                continue
            }
            const raw = fs.readFileSync(path.join(MAIL_DIR, file), 'latin1')
            if (raw.includes(`To: ${recipient}`)) {
                const body = raw.slice(raw.indexOf('\r\n\r\n') + 4)
                return /quoted-printable/i.test(raw) ? decodeQuotedPrintable(body) : body
            }
        }
        await new Promise(resolve => setTimeout(resolve, 250))
    }
    throw new Error(`No mail to ${recipient} within ${timeoutMs} ms`)
}
