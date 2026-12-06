<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { request } from '../api/http'

interface Segment {
  id: string
  seq: number
  startMs: number
  endMs: number
  text: string
  speaker: string | null
  confidence: number
}

interface Meeting {
  id: string
  title: string
  status: string
  startedAtMs: number
  createdAtMs: number
  segmentCount: number
}

interface TranscriptView {
  meetingId: string
  segments: Segment[]
}

interface Progress {
  meetingId: string
  stage: string
  done: number
  total: number
}

const route = useRoute()
const meetingId = route.params.id as string
/** 从笔记页跳过来的段 id，用来滚动到原文并高亮。 */
const highlightSeg = (route.query.seg as string) || ''

const meeting = ref<Meeting | null>(null)
const segments = ref<Segment[]>([])
const progress = ref<Progress | null>(null)
const error = ref('')
let timer: number | undefined
let source: EventSource | undefined

const running = computed(() => {
  const s = meeting.value?.status
  return s === 'UPLOADED' || s === 'TRANSCRIBING' || s === 'SUMMARIZING'
})

const percent = computed(() => {
  const p = progress.value
  if (!p || p.total <= 0) return 0
  return Math.min(100, Math.round((p.done * 100) / p.total))
})

/** 毫秒转 mm:ss（超过一小时显示 h:mm:ss）。 */
function clock(ms: number): string {
  const total = Math.floor(ms / 1000)
  const h = Math.floor(total / 3600)
  const m = Math.floor((total % 3600) / 60)
  const s = total % 60
  const pad = (n: number) => String(n).padStart(2, '0')
  return h > 0 ? `${h}:${pad(m)}:${pad(s)}` : `${pad(m)}:${pad(s)}`
}

async function refresh() {
  try {
    // 接口返回 { meeting, segmentCount }，这里只取会议本体
    meeting.value = (await request<{ meeting: Meeting }>(`/api/meetings/${meetingId}`)).meeting
    segments.value = (await request<TranscriptView>(`/api/meetings/${meetingId}/transcript`)).segments
    error.value = ''
  } catch (e) {
    error.value = e instanceof Error ? e.message : String(e)
  }
}

/** 轮询兜底：SSE 断线或阶段切换时，10 秒内仍能追上进度。 */
function scheduleRefresh() {
  window.clearTimeout(timer)
  if (!running.value) return
  timer = window.setTimeout(async () => {
    await refresh()
    scheduleRefresh()
  }, 1500)
}

onMounted(async () => {
  await refresh()
  await scrollToHighlight()
  progress.value = await request<Progress>(`/api/meetings/${meetingId}/progress`)
  scheduleRefresh()
  source = new EventSource(`/api/meetings/${meetingId}/events`)
  source.addEventListener('progress', (ev) => {
    progress.value = JSON.parse((ev as MessageEvent).data) as Progress
  })
  source.onerror = () => {
    // 浏览器会自动重连；这里不关闭，交给重连机制
  }
})

onBeforeUnmount(() => {
  window.clearTimeout(timer)
  source?.close()
})

/** 从笔记跳进来时，等正文渲染完再滚到那一段。 */
async function scrollToHighlight() {
  if (!highlightSeg) return
  await new Promise((r) => window.setTimeout(r, 50))
  const el = document.getElementById(`seg-${highlightSeg}`)
  el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

const archiving = ref(false)

/** 归档：同步写 Markdown 到本地目录，成功后提示路径。 */
async function archive() {
  archiving.value = true
  try {
    const data = await request<{ path: string }>(`/api/meetings/${encodeURIComponent(meetingId)}/archive`, {
      method: 'POST'
    })
    ElMessage.success(`已归档：${data.path}`)
  } catch (e: any) {
    ElMessage.error(e.message ?? '归档失败')
  } finally {
    archiving.value = false
  }
}

async function copyText() {
  const text = segments.value
    .map((s) => `[${clock(s.startMs)}] ${s.speaker ?? 'S?'} ${s.text}`)
    .join('\n')
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('全文已复制')
  } catch {
    ElMessage.warning('浏览器不允许写剪贴板，请手动选中复制')
  }
}
</script>

<template>
  <section class="page">
    <el-page-header :content="meeting?.title ?? '会议详情'" @back="$router.push('/upload')" />

    <el-card v-if="meeting" class="card">
      <div class="meta">
        <el-tag :type="meeting.status === 'TRANSCRIBED' || meeting.status === 'DONE' ? 'success' : 'warning'">
          {{ meeting.status }}
        </el-tag>
        <span>{{ segments.length }} 段</span>
        <span>创建于 {{ new Date(meeting.createdAtMs).toLocaleString() }}</span>
        <el-button size="small" text @click="refresh">刷新</el-button>
        <el-button size="small" type="primary" plain @click="$router.push(`/notes/${meetingId}`)">笔记</el-button>
        <el-button size="small" plain :loading="archiving" @click="archive">归档</el-button>
        <el-button size="small" text @click="copyText">复制全文</el-button>
      </div>

      <el-progress
        v-if="running"
        :percentage="percent"
        :status="percent >= 100 ? 'success' : undefined"
        :stroke-width="10"
      >
        <span class="hint">{{ progress?.stage ?? '排队中' }} {{ progress?.done ?? 0 }}/{{ progress?.total ?? 0 }}</span>
      </el-progress>

      <el-empty v-if="!segments.length && !running" :description="error || '还没有转写内容'" />
    </el-card>

    <div class="segments">
      <div
        v-for="s in segments"
        :id="`seg-${s.id}`"
        :key="s.id"
        class="segment"
        :class="{ highlight: s.id === highlightSeg }"
      >
        <span class="time">{{ clock(s.startMs) }}</span>
        <span class="speaker">{{ s.speaker ?? 'S?' }}</span>
        <span class="text">{{ s.text }}</span>
      </div>
    </div>
  </section>
</template>

<style scoped>
.page {
  padding: 8px 4px;
}
.card {
  margin: 12px 0;
}
.meta {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 8px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.segments {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.segment {
  display: grid;
  grid-template-columns: 56px 40px 1fr;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 6px;
  line-height: 1.6;
}
.segment:hover {
  background: var(--el-fill-color-light);
}
.segment.highlight {
  background: var(--el-color-primary-light-9);
  box-shadow: inset 2px 0 0 var(--el-color-primary);
}
.time {
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
  font-size: 13px;
}
.speaker {
  color: var(--el-color-primary);
  font-size: 13px;
}
.text {
  white-space: pre-wrap;
}
</style>