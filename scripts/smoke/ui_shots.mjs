// 用 CDP 驱动真实 Chrome 逐页截图，做交付前的"看得见"的证据。
// 用法：node scripts/smoke/ui_shots.mjs [baseUrl] [outDir]
import { mkdirSync } from 'node:fs'
import { join } from 'node:path'

const base = process.argv[2] ?? 'http://localhost:5173'
const outDir = process.argv[3] ?? '.run/ui-shots'
mkdirSync(outDir, { recursive: true })

const targets = await (await fetch('http://127.0.0.1:9222/json')).json()
const page = targets.find((t) => t.type === 'page')
if (!page) throw new Error('没有可用的 Chrome 页面目标')

const ws = new WebSocket(page.webSocketDebuggerUrl)
let nextId = 1
const pending = new Map()
ws.addEventListener('message', (ev) => {
  const msg = JSON.parse(ev.data)
  if (msg.id && pending.has(msg.id)) {
    const { resolve, reject } = pending.get(msg.id)
    pending.delete(msg.id)
    msg.error ? reject(new Error(JSON.stringify(msg.error))) : resolve(msg.result)
  }
})
await new Promise((r) => ws.addEventListener('open', r, { once: true }))

function send(method, params = {}) {
  const id = nextId++
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject })
    ws.send(JSON.stringify({ id, method, params }))
  })
}

async function evaluate(expression, awaitPromise = true) {
  const res = await send('Runtime.evaluate', { expression, awaitPromise, returnByValue: true, timeout: 180000 })
  if (res.exceptionDetails) {
    throw new Error('页面脚本异常: ' + JSON.stringify(res.exceptionDetails.exception?.description ?? res.exceptionDetails))
  }
  return res.result?.value
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms))

async function goto(hash) {
  await send('Page.navigate', { url: `${base}/#/${hash}` })
  await sleep(2500)
}

async function shot(name) {
  const { data } = await send('Page.captureScreenshot', { format: 'png' })
  const file = join(outDir, `${name}.png`)
  const { writeFileSync } = await import('node:fs')
  writeFileSync(file, Buffer.from(data, 'base64'))
  console.log('saved', file)
}

async function api(path) {
  return evaluate(`fetch('${base}/api/${path}').then(r => r.json())`)
}

await send('Page.enable')
await send('Emulation.setDeviceMetricsOverride', { width: 1440, height: 1000, deviceScaleFactor: 1, mobile: false })
// 先落到应用同源页面，后面页面内的 fetch('/api/...') 才有正确的 origin
await goto('upload')
const query = process.argv[4] ?? '上传'

const meetings = await api('meetings?limit=5')
const meetingId = meetings?.data?.[0]?.meeting?.id
console.log('meeting', meetingId)

await goto('upload')
await shot('01-upload')

await goto(`meetings/${meetingId}`)
await shot('02-meeting')

await goto(`notes/${meetingId}`)
await shot('03-note')

await goto('search')
await evaluate(`(() => {
  const input = document.querySelector('input[type=text], .search-input input, input')
  if (input) { input.value = ${JSON.stringify(query)}; input.dispatchEvent(new Event('input', { bubbles: true })) }
  return true
})()`)
await sleep(600)
await evaluate(`(() => {
  const buttons = [...document.querySelectorAll('button')]
  const b = buttons.find((x) => /搜索/.test(x.textContent || ''))
  if (b) b.click()
  return true
})()`)
await sleep(2500)
await shot('04-search')

await goto('archives')
await shot('05-archive')

await goto('audit')
await sleep(1500)
await shot('06-audit')

await goto('settings')
await shot('07-settings')

console.log('done')
process.exit(0)
