<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { request } from '../api/http'

interface ArchiveItem {
  meetingId: string
  path: string
  title: string
  fileName: string
  archivedAtMs: number
}

interface RecycleItem {
  meetingId: string
  title: string
  originPath: string
  deletedAtMs: number
  purgeAtMs: number
}

interface RuleItem {
  id: string
  name: string
  priority: number
  matchKind: string
  matchValue: string
  dirTemplate: string
  enabled: boolean
}

const items = ref<ArchiveItem[]>([])
const recycle = ref<RecycleItem[]>([])
const rules = ref<RuleItem[]>([])
const total = ref(0)
const loading = ref(false)
const tab = ref<'archives' | 'recycle' | 'rules'>('archives')

const preview = ref<{ title: string; html: string; path: string } | null>(null)
const previewOpen = computed({
  get: () => preview.value !== null,
  set: (v: boolean) => {
    if (!v) preview.value = null
  }
})

const groups = computed(() => {
  const map = new Map<string, ArchiveItem[]>()
  for (const item of items.value) {
    const dir = item.path.replace(/[\\/][^\\/]+$/, '')
    // 只显示归档根目录之后的相对层级，别把本机绝对路径糊到界面上
    // （归档根默认是 data/archive，也兼容 data/archives 这种写法）
    const key = dir.replace(/.*[\\/]archives?[\\/]?/i, '') || dir
    if (!map.has(key)) map.set(key, [])
    map.get(key)!.push(item)
  }
  return [...map.entries()].map(([dir, list]) => ({ dir, list }))
})

async function loadArchives() {
  loading.value = true
  try {
    const data = await request<{ total: number; items: ArchiveItem[] }>('/api/archives?limit=200')
    items.value = data.items
    total.value = data.total
  } catch (e: any) {
    ElMessage.error(e.message ?? '加载归档失败')
  } finally {
    loading.value = false
  }
}

async function loadRecycle() {
  try {
    const data = await request<{ items: RecycleItem[] }>('/api/recycle-bin?limit=200')
    recycle.value = data.items
  } catch (e: any) {
    ElMessage.error(e.message ?? '加载回收站失败')
  }
}

async function loadRules() {
  try {
    rules.value = await request<RuleItem[]>('/api/archive-rules')
  } catch (e: any) {
    ElMessage.error(e.message ?? '加载规则失败')
  }
}

async function openPreview(item: ArchiveItem) {
  try {
    const resp = await fetch(`/api/archives/${encodeURIComponent(item.meetingId)}/export`)
    if (!resp.ok) throw new Error(`HTTP ${resp.status}`)
    const md = await resp.text()
    preview.value = { title: item.title, html: renderMarkdown(md), path: item.path }
  } catch (e: any) {
    ElMessage.error(`读取归档失败：${e.message}`)
  }
}

async function remove(item: ArchiveItem) {
  await ElMessageBox.confirm(`把「${item.title}」移入回收站？原文件会被移动到 .recycle，30 天内可恢复。`, '删除确认', {
    confirmButtonText: '移入回收站',
    cancelButtonText: '取消',
    type: 'warning'
  })
  try {
    await request(`/api/archives/${encodeURIComponent(item.meetingId)}`, { method: 'DELETE' })
    ElMessage.success('已移入回收站')
    if (preview.value) preview.value = null
    await Promise.all([loadArchives(), loadRecycle()])
  } catch (e: any) {
    ElMessage.error(e.message ?? '删除失败')
  }
}

async function restore(item: RecycleItem) {
  try {
    await request(`/api/archives/${encodeURIComponent(item.meetingId)}/restore`, { method: 'POST' })
    ElMessage.success('已恢复')
    await Promise.all([loadArchives(), loadRecycle()])
  } catch (e: any) {
    ElMessage.error(e.message ?? '恢复失败')
  }
}

async function saveRules() {
  try {
    await request('/api/archive-rules', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(rules.value)
    })
    ElMessage.success('规则已保存，之后归档的会议按新规则落盘（旧文件不动）')
    await loadRules()
  } catch (e: any) {
    ElMessage.error(e.message ?? '保存失败')
  }
}

function addRule() {
  rules.value.push({
    id: `rule-${Date.now()}`,
    name: '新规则',
    priority: 10,
    matchKind: 'ALL',
    matchValue: '',
    dirTemplate: '回声笔记/{yyyy-MM}',
    enabled: true
  })
}

function fmtTime(ms: number) {
  return new Date(ms).toLocaleString('zh-CN', { hour12: false })
}

// 极简 Markdown 渲染：只覆盖归档文件里实际会出现的语法（标题/粗体/列表/表格/行内码）
function escapeHtml(s: string) {
  return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
}

function inline(s: string) {
  return escapeHtml(s)
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
    .replace(/`([^`]+)`/g, '<code>$1</code>')
}

function renderMarkdown(md: string): string {
  const lines = md.split(/\r?\n/)
  const out: string[] = []
  let i = 0
  let inList = false
  const closeList = () => {
    if (inList) {
      out.push('</ul>')
      inList = false
    }
  }
  while (i < lines.length) {
    const line = lines[i]
    if (/^\s*$/.test(line)) {
      closeList()
      i++
      continue
    }
    if (/^###\s+/.test(line)) {
      closeList()
      out.push(`<h4>${inline(line.replace(/^###\s+/, ''))}</h4>`)
    } else if (/^##\s+/.test(line)) {
      closeList()
      out.push(`<h3>${inline(line.replace(/^##\s+/, ''))}</h3>`)
    } else if (/^#\s+/.test(line)) {
      closeList()
      out.push(`<h2>${inline(line.replace(/^#\s+/, ''))}</h2>`)
    } else if (/^\|/.test(line)) {
      closeList()
      const rows: string[][] = []
      while (i < lines.length && /^\|/.test(lines[i])) {
        rows.push(lines[i].split('|').slice(1, -1).map((c) => c.trim()))
        i++
      }
      const body = rows.filter((r) => !r.every((c) => /^-+$/.test(c) || c === ''))
      if (body.length) {
        out.push('<table>')
        body.forEach((r, idx) => {
          out.push('<tr>' + r.map((c) => (idx === 0 ? `<th>${inline(c)}</th>` : `<td>${inline(c)}</td>`)).join('') + '</tr>')
        })
        out.push('</table>')
      }
      continue
    } else if (/^-\s+/.test(line) || /^\*\s+/.test(line)) {
      if (!inList) {
        out.push('<ul>')
        inList = true
      }
      out.push(`<li>${inline(line.replace(/^[-*]\s+/, ''))}</li>`)
    } else {
      closeList()
      out.push(`<p>${inline(line)}</p>`)
    }
    i++
  }
  closeList()
  return out.join('\n')
}

onMounted(async () => {
  await Promise.all([loadArchives(), loadRecycle(), loadRules()])
})
</script>

<template>
  <section class="page">
    <header class="head">
      <h2>归档</h2>
      <span class="hint">已归档 {{ total }} 场；删除进回收站，30 天内可恢复</span>
    </header>

    <el-tabs v-model="tab">
      <el-tab-pane label="归档文件" name="archives">
        <el-empty v-if="!loading && !groups.length" description="还没有归档。打开一场会议，点「归档」即可。" />
        <div v-for="g in groups" :key="g.dir" class="group">
          <div class="dir">📁 {{ g.dir || '（根目录）' }}</div>
          <div class="files">
            <div v-for="item in g.list" :key="item.meetingId" class="file">
              <a class="name" @click="openPreview(item)">{{ item.fileName }}</a>
              <span class="meta">{{ item.title }} · {{ fmtTime(item.archivedAtMs) }}</span>
              <el-button link type="danger" @click="remove(item)">删除</el-button>
            </div>
          </div>
        </div>
      </el-tab-pane>

      <el-tab-pane label="回收站" name="recycle">
        <el-empty v-if="!recycle.length" description="回收站是空的" />
        <el-table v-else :data="recycle" size="small">
          <el-table-column prop="title" label="会议" min-width="160" />
          <el-table-column prop="originPath" label="原路径" min-width="260" show-overflow-tooltip />
          <el-table-column label="删除时间" width="170">
            <template #default="{ row }">{{ fmtTime(row.deletedAtMs) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="100">
            <template #default="{ row }">
              <el-button link type="primary" @click="restore(row)">恢复</el-button>
            </template>
          </el-table-column>
        </el-table>
      </el-tab-pane>

      <el-tab-pane label="目录规则" name="rules">
        <p class="hint">
          按优先级匹配：TAG（打标）、PROJECT（项目）、DURATION（时长）、ALL（兜底）。同分时越"具体"越优先。
          模板支持 <code>{yyyy-MM}</code>、<code>{yyyy-MM-dd}</code>、<code>{project}</code>、<code>{tag}</code>。
        </p>
        <el-table :data="rules" size="small">
          <el-table-column label="启用" width="70">
            <template #default="{ row }"><el-switch v-model="row.enabled" /></template>
          </el-table-column>
          <el-table-column label="名称" min-width="120">
            <template #default="{ row }"><el-input v-model="row.name" size="small" /></template>
          </el-table-column>
          <el-table-column label="范围" width="130">
            <template #default="{ row }">
              <el-select v-model="row.matchKind" size="small">
                <el-option label="全部" value="ALL" />
                <el-option label="打标" value="TAG" />
                <el-option label="项目" value="PROJECT" />
                <el-option label="时长" value="DURATION" />
              </el-select>
            </template>
          </el-table-column>
          <el-table-column label="条件" width="140">
            <template #default="{ row }"><el-input v-model="row.matchValue" size="small" placeholder="如 >=3600000" /></template>
          </el-table-column>
          <el-table-column label="目录模板" min-width="200">
            <template #default="{ row }"><el-input v-model="row.dirTemplate" size="small" /></template>
          </el-table-column>
          <el-table-column label="优先级" width="90">
            <template #default="{ row }"><el-input-number v-model="row.priority" size="small" :min="0" :max="999" /></template>
          </el-table-column>
        </el-table>
        <div class="actions">
          <el-button size="small" @click="addRule">添加规则</el-button>
          <el-button size="small" type="primary" @click="saveRules">保存规则</el-button>
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="previewOpen" :title="preview?.title" width="720px" top="6vh">
      <div class="md" v-html="preview?.html"></div>
      <div class="path">{{ preview?.path }}</div>
    </el-dialog>
  </section>
</template>

<style scoped>
.page { padding: 8px 4px; }
.head { display: flex; align-items: baseline; gap: 12px; }
.hint { color: #888; font-size: 12px; }
.group { margin: 12px 0; }
.dir { font-weight: 600; color: #555; margin-bottom: 6px; }
.files { display: flex; flex-direction: column; gap: 4px; }
.file { display: flex; align-items: center; gap: 10px; padding: 4px 8px; border-radius: 6px; }
.file:hover { background: #f5f7fa; }
.name { color: #1a73e8; cursor: pointer; flex: 1; }
.meta { color: #999; font-size: 12px; }
.actions { margin-top: 10px; display: flex; gap: 8px; }
.md { line-height: 1.7; }
.md :deep(h2) { font-size: 20px; margin: 8px 0; }
.md :deep(h3) { font-size: 16px; margin: 14px 0 6px; }
.md :deep(h4) { font-size: 14px; margin: 12px 0 4px; }
.md :deep(table) { border-collapse: collapse; margin: 8px 0; }
.md :deep(th), .md :deep(td) { border: 1px solid #e4e7ed; padding: 4px 10px; font-size: 13px; }
.md :deep(code) { background: #f5f7fa; padding: 1px 4px; border-radius: 3px; }
.path { color: #aaa; font-size: 12px; margin-top: 10px; word-break: break-all; }
</style>
