<script setup lang="ts">
import { computed, onMounted, onBeforeUnmount, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { request } from '../api/http'
import {
  completeUpload,
  initUpload,
  putChunk,
  resumeUpload,
  sha256Of,
  type InitResult,
  type ResumeInfo
} from '../api/upload'

const STORAGE_KEY = 'echo.upload.session'
const CONCURRENCY = 2

const file = ref<File | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const sessionId = ref<string | null>(null)
const chunkSize = ref(0)
const totalChunks = ref(0)
const missing = ref<number[]>([])
const uploadedBytes = ref(0)
const totalBytes = ref(0)
const uploading = ref(false)
const paused = ref(false)
const assetId = ref<string | null>(null)
const errorText = ref('')
const speedBps = ref(0)

interface MeetingRow {
  meeting: { id: string; title: string; status: string; createdAtMs: number }
  segmentCount: number
}
const meetings = ref<MeetingRow[]>([])

let startedAt = 0
let startedBytes = 0
let cancelToken = 0

const percent = computed(() => {
  if (!totalBytes.value) return 0
  return Math.min(100, Math.floor((uploadedBytes.value / totalBytes.value) * 100))
})

const speedText = computed(() => {
  if (!speedBps.value) return '—'
  const mb = speedBps.value / 1024 / 1024
  return `${mb.toFixed(1)} MB/s`
})

const etaText = computed(() => {
  if (!speedBps.value) return '—'
  const left = (totalBytes.value - uploadedBytes.value) / speedBps.value
  if (!Number.isFinite(left) || left <= 0) return '0s'
  const m = Math.floor(left / 60)
  const s = Math.round(left % 60)
  return m > 0 ? `${m}m ${s}s` : `${s}s`
})

function chunkLength(index: number): number {
  const start = index * chunkSize.value
  return Math.min(chunkSize.value, totalBytes.value - start)
}

function applyInit(res: InitResult) {
  sessionId.value = res.sessionId
  chunkSize.value = res.chunkSize
  totalChunks.value = res.totalChunks
  missing.value = [...res.missing]
  const done = res.totalChunks - res.missing.length
  uploadedBytes.value = done * res.chunkSize
  if (file.value) {
    totalBytes.value = file.value.size
    localStorage.setItem(
      STORAGE_KEY,
      JSON.stringify({ sessionId: res.sessionId, filename: file.value.name, size: file.value.size })
    )
  }
}

function applyResume(info: ResumeInfo) {
  sessionId.value = info.sessionId
  chunkSize.value = info.chunkSize
  totalChunks.value = info.totalChunks
  missing.value = [...info.missing]
  totalBytes.value = info.size
  uploadedBytes.value = info.size - info.missing.reduce((n, i) => n + chunkLength(i), 0)
}

async function pick(f: File) {
  errorText.value = ''
  assetId.value = null
  file.value = f
  totalBytes.value = f.size
  uploadedBytes.value = 0
  sessionId.value = null
  try {
    const sha = await sha256Of(f)
    const res = await initUpload({ filename: f.name, size: f.size, sha256: sha })
    if (res.status === 'DEDUP') {
      assetId.value = res.assetId
      ElMessage.success('这个文件之前传过，直接复用（秒传）')
      localStorage.removeItem(STORAGE_KEY)
      return
    }
    applyInit(res)
    if (res.status === 'RESUMABLE' && res.received.length > 0) {
      ElMessage.info(`发现未完成的上传，已跳过 ${res.received.length} 片`)
    }
  } catch (e) {
    errorText.value = (e as Error).message
  }
}

function openPicker() {
  fileInput.value?.click()
}

function onDragOver(ev: DragEvent) {
  ev.preventDefault()
}

function onDrop(ev: DragEvent) {
  ev.preventDefault()
  const f = ev.dataTransfer?.files?.[0]
  if (f) void pick(f)
}

function onInputChange(ev: Event) {
  const input = ev.target as HTMLInputElement
  const f = input.files?.[0]
  if (f) void pick(f)
}

async function runUpload() {
  if (!file.value || !sessionId.value || uploading.value) return
  uploading.value = true
  paused.value = false
  const token = ++cancelToken
  startedAt = performance.now()
  startedBytes = uploadedBytes.value
  const queue = [...missing.value]
  errorText.value = ''

  // 失败重试 3 次（指数退避），断网恢复后能接着传
  const uploadOne = async (index: number) => {
    const start = index * chunkSize.value
    const piece = file.value!.slice(start, start + chunkLength(index))
    for (let attempt = 1; ; attempt++) {
      if (token !== cancelToken || paused.value) return
      try {
        await putChunk(sessionId.value!, index, piece)
        uploadedBytes.value += piece.size
        const elapsed = (performance.now() - startedAt) / 1000
        speedBps.value = elapsed > 0 ? (uploadedBytes.value - startedBytes) / elapsed : 0
        return
      } catch (e) {
        if (attempt >= 3) throw e
        await new Promise((r) => setTimeout(r, 500 * attempt))
      }
    }
  }

  const workers = Array.from({ length: Math.min(CONCURRENCY, queue.length) }, async () => {
    while (queue.length > 0 && !paused.value && token === cancelToken) {
      const index = queue.shift()!
      await uploadOne(index)
    }
  })

  try {
    await Promise.all(workers)
    if (paused.value || token !== cancelToken) {
      ElMessage.info('已暂停，随时可以继续')
      return
    }
    const done = await completeUpload(sessionId.value)
    assetId.value = done.assetId
    sessionId.value = null
    localStorage.removeItem(STORAGE_KEY)
    ElMessage.success(done.dedup ? '上传完成（服务端判定秒传）' : '上传完成，已投递转写任务')
  } catch (e) {
    errorText.value = (e as Error).message
  } finally {
    uploading.value = false
  }
}

async function resumeLast() {
  const raw = localStorage.getItem(STORAGE_KEY)
  if (!raw) {
    ElMessage.info('没有可续传的记录')
    return
  }
  try {
    const saved = JSON.parse(raw) as { sessionId: string; filename: string; size: number }
    const info = await resumeUpload(saved.sessionId)
    sessionId.value = saved.sessionId
    applyResume(info)
    ElMessage.success(`找到「${saved.filename}」的进度，请重新选择同一个文件后继续`)
  } catch {
    localStorage.removeItem(STORAGE_KEY)
    ElMessage.warning('上次的会话已过期，请重新上传')
  }
}

function pause() {
  paused.value = true
  uploading.value = false
}

function reset() {
  cancelToken++
  file.value = null
  sessionId.value = null
  assetId.value = null
  uploadedBytes.value = 0
  totalBytes.value = 0
  missing.value = []
  speedBps.value = 0
  errorText.value = ''
}

async function loadMeetings() {
  try {
    meetings.value = await request<MeetingRow[]>('/api/meetings?limit=10')
  } catch {
    meetings.value = []
  }
}

onMounted(() => {
  void loadMeetings()
  if (localStorage.getItem(STORAGE_KEY)) {
    void resumeLast()
  }
})

onBeforeUnmount(() => {
  cancelToken++
})
</script>

<template>
  <section class="page">
    <el-card shadow="never">
      <template #header>
        <div class="card-head">
          <span>上传会议录音</span>
          <el-tag v-if="sessionId" type="warning" effect="plain">有未完成的上传</el-tag>
        </div>
      </template>

      <div
        class="drop-zone"
        :class="{ dragging: uploading }"
        @dragover="onDragOver"
        @drop="onDrop"
        @click="openPicker"
      >
        <p class="drop-title">把音频拖到这里，或点击选择文件</p>
        <p class="drop-hint">支持 m4a / mp3 / wav / mp4，单文件上限 2GB，分片 5MB，断了能续</p>
        <input
          ref="fileInput"
          type="file"
          accept="audio/*,video/mp4"
          class="hidden-input"
          @change="onInputChange"
        />
      </div>

      <el-descriptions v-if="file" :column="3" border class="meta">
        <el-descriptions-item label="文件">{{ file.name }}</el-descriptions-item>
        <el-descriptions-item label="大小">{{ (file.size / 1024 / 1024).toFixed(1) }} MB</el-descriptions-item>
        <el-descriptions-item label="分片">{{ totalChunks }} × {{ (chunkSize / 1024 / 1024).toFixed(0) }}MB</el-descriptions-item>
      </el-descriptions>

      <el-progress
        v-if="file && !assetId"
        :percentage="percent"
        :stroke-width="18"
        :text-inside="true"
        class="progress"
      />

      <div v-if="file && !assetId" class="toolbar">
        <el-button type="primary" :disabled="uploading || !sessionId" @click="runUpload">
          {{ uploadedBytes > 0 ? '继续上传' : '开始上传' }}
        </el-button>
        <el-button :disabled="!uploading" @click="pause">暂停</el-button>
        <el-button @click="reset">清空</el-button>
        <span class="stat">速度 {{ speedText }} ｜ 剩余 {{ etaText }}</span>
      </div>

      <el-alert v-if="errorText" type="error" :closable="false" :title="errorText" class="alert" />
      <el-alert
        v-if="assetId"
        type="success"
        :closable="false"
        :title="`已入库：${assetId}`"
        description="转写任务已进入队列，稍后可在会议页查看结果。"
      />
    </el-card>

    <el-card shadow="never" class="recent">
      <template #header>
        <div class="card-head">
          <span>最近会议</span>
          <el-button size="small" text @click="loadMeetings">刷新</el-button>
        </div>
      </template>
      <el-empty v-if="!meetings.length" description="还没有会议，先上传一段录音" :image-size="80" />
      <div v-for="row in meetings" :key="row.meeting.id" class="meeting-row">
        <router-link :to="`/meetings/${row.meeting.id}`" class="meeting-title">
          {{ row.meeting.title }}
        </router-link>
        <el-tag size="small" :type="row.meeting.status === 'TRANSCRIBED' || row.meeting.status === 'DONE' ? 'success' : 'warning'">
          {{ row.meeting.status }}
        </el-tag>
        <span class="stat">{{ row.segmentCount }} 段</span>
        <span class="stat">{{ new Date(row.meeting.createdAtMs).toLocaleString() }}</span>
      </div>
    </el-card>
  </section>
</template>

<style scoped>
.page { padding: 8px 4px; }
.card-head { display: flex; justify-content: space-between; align-items: center; }
.drop-zone {
  border: 1.5px dashed var(--el-border-color);
  border-radius: 10px;
  padding: 48px 16px;
  text-align: center;
  cursor: pointer;
  transition: border-color 0.2s, background 0.2s;
}
.drop-zone:hover { border-color: var(--el-color-primary); background: var(--el-fill-color-blank); }
.drop-title { font-size: 16px; margin: 0 0 8px; }
.drop-hint { color: var(--el-text-color-secondary); font-size: 13px; margin: 0; }
.hidden-input { display: none; }
.meta { margin-top: 16px; }
.progress { margin-top: 16px; }
.toolbar { display: flex; align-items: center; gap: 12px; margin-top: 16px; }
.stat { color: var(--el-text-color-secondary); font-size: 13px; }
.alert { margin-top: 16px; }
.recent { margin-top: 16px; }
.meeting-row {
  display: flex; align-items: center; gap: 12px;
  padding: 8px 4px; border-bottom: 1px solid var(--el-border-color-lighter);
}
.meeting-row:last-child { border-bottom: none; }
.meeting-title { flex: 1; color: var(--el-color-primary); text-decoration: none; }
.meeting-title:hover { text-decoration: underline; }
</style>