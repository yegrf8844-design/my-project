// Exercise the packaged page in real Chromium, with a fake Puter provider.
import { createServer } from 'node:http'
import { readFile } from 'node:fs/promises'
import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { strict as assert } from 'node:assert'
import { randomUUID } from 'node:crypto'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const page = await readFile('app/src/main/assets/connect.html', 'utf8')
const nonce = randomUUID()
const html = page.replace('<script src="https://js.puter.com/v2/"></script>',
  '<script>window.puter={auth:{signIn:async()=>({success:true,token:"test-session-for-browser-only"})}}</script>') +
  '<script>document.querySelector("button").click()</script>'
assert(!html.includes('src="https:'))
let origin, submission
const server = createServer(async (req, res) => {
  if (req.url === '/' + nonce && req.method === 'GET') {
    res.writeHead(200, {'Content-Type':'text/html; charset=UTF-8','Referrer-Policy':'no-referrer'})
    return res.end(html)
  }
  if (req.url === '/' + nonce + '/connect' && req.method === 'POST') {
    origin = req.headers.origin
    let body = ''
    for await (const chunk of req) body += chunk
    submission = JSON.parse(body)
    return res.end('OK')
  }
  res.writeHead(404).end()
})
server.listen(0,'127.0.0.1')
await once(server,'listening')
try {
  const site = 'http://127.0.0.1:' + server.address().port
  const child = spawn('google-chrome', [
    '--headless','--disable-background-networking','--disable-gpu','--no-first-run',
    '--user-data-dir=' + join(tmpdir(), 'svitlo-' + nonce), '--dump-dom',
    '--virtual-time-budget=4000', site + '/' + nonce
  ], {timeout: 20000,stdio:['ignore','pipe','inherit']})
  let dom = ''
  child.stdout.on('data', data => dom += data)
  const [code] = await once(child,'exit')
  assert.equal(code,0)
  assert.equal(origin,site)
  assert.equal(submission.token,'test-session-for-browser-only')
  assert(dom.includes('Готово.'))
  console.log('Chrome same-origin login callback passed')
} finally { server.close() }
