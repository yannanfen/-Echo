// 用 CDP 驱动真实 Chrome 走一遍上传页：伪造 drop 事件 → 点「开始上传」→ 等成功提示。
// 用法：node scripts/smoke/ui_drop.mjs [url] [mb]
const url = process.argv[2] ?? 'http://localhost:4173/#/upload'
const mb = Number(process.argv[3] ?? 12)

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
  const res = await send('Runtime.evaluate', {
    expression,
    awaitPromise,
    returnByValue: true,
    timeout: 180000
  })
  if (res.exceptionDetails) {
    throw new Error('页面脚本异常: ' + JSON.stringify(res.exceptionDetails.exception?.description ?? res.exceptionDetails))
  }
  return res.result.value
}

await send('Page.enable')
await send('Runtime.enable')
await send('Page.navigate', { url })
await new Promise((r) => setTimeout(r, 2500))

const result = await evaluate(`(async () => {
  const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
  const size = ${mb} * 1024 * 1024;
  const buf = new Uint8Array(size);
  for (let off = 0; off < size; off += 65536) {
    crypto.getRandomValues(buf.subarray(off, Math.min(off + 65536, size)));
  }
  const file = new File([buf], 'ui-smoke-${mb}mb.m4a', { type: 'audio/mp4' });
  const dt = new DataTransfer();
  dt.items.add(file);
  const zone = document.querySelector('.drop-zone');
  if (!zone) throw new Error('上传区域没渲染出来');
  zone.dispatchEvent(new DragEvent('drop', { dataTransfer: dt, bubbles: true, cancelable: true }));
  await sleep(1500);

  const findBtn = (text) => [...document.querySelectorAll('button')].find((b) => b.textContent.includes(text));
  const start = findBtn('开始上传') || findBtn('继续上传');
  if (!start) throw new Error('没找到开始上传按钮: ' + [...document.querySelectorAll('button')].map((b) => b.textContent.trim()).join('|'));
  start.click();

  const deadline = Date.now() + 150000;
  while (Date.now() < deadline) {
    const ok = document.querySelector('.el-alert--success');
    if (ok) return 'SUCCESS: ' + ok.textContent.trim().slice(0, 120);
    const err = document.querySelector('.el-alert--error');
    if (err) return 'ERROR: ' + err.textContent.trim().slice(0, 200);
    await sleep(500);
  }
  const pct = document.querySelector('.el-progress__text')?.textContent?.trim();
  return 'TIMEOUT progress=' + pct;
})()`)

console.log(result)
ws.close()
process.exit(result.startsWith('SUCCESS') ? 0 : 1)
