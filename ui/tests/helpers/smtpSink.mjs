// Minimal SMTP sink for the E2E suite: it accepts every message on localhost and writes it to
// MAIL_SINK_DIR as one .eml file. Plain Node, no dependency. Test use only: no TLS, no AUTH.
// Usage: node tests/helpers/smtpSink.mjs (port 2525, directory test-results/mail-sink)
import fs from 'node:fs'
import net from 'node:net'
import path from 'node:path'

const port = Number(process.env.MAIL_SINK_PORT ?? 2525)
const dir = path.resolve(process.env.MAIL_SINK_DIR ?? 'test-results/mail-sink')
fs.rmSync(dir, { recursive: true, force: true })
fs.mkdirSync(dir, { recursive: true })
let count = 0

net.createServer(socket => {
    let buffer = ''
    let inData = false
    let message = ''
    const reply = line => socket.write(line + '\r\n')
    reply('220 smtp-sink ready')
    socket.on('data', chunk => {
        buffer += chunk.toString('latin1')
        let index
        while ((index = buffer.indexOf('\r\n')) >= 0) {
            const line = buffer.slice(0, index)
            buffer = buffer.slice(index + 2)
            if (inData) {
                if (line === '.') {
                    inData = false
                    count += 1
                    fs.writeFileSync(path.join(dir, `${Date.now()}-${count}.eml`), message, 'latin1')
                    message = ''
                    reply('250 OK')
                } else {
                    message += (line.startsWith('..') ? line.slice(1) : line) + '\r\n'
                }
                continue
            }
            const command = line.slice(0, 4).toUpperCase()
            if (command === 'EHLO' || command === 'HELO') {
                reply('250 smtp-sink')
            } else if (command === 'DATA') {
                inData = true
                reply('354 End data with <CR><LF>.<CR><LF>')
            } else if (command === 'QUIT') {
                reply('221 Bye')
                socket.end()
            } else {
                reply('250 OK')
            }
        }
    })
}).listen(port, '127.0.0.1', () => console.log(`smtp-sink listening on ${port}, writing to ${dir}`))
