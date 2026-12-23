<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { request } from '../api/http'

interface SearchHit {
  chunkId: string
  meetingId: string
  meetingTitle: string
  startMs: number
  endMs: number
  snippet: string
  text: string
  score: number
}

interface AskAnswer {
  answer: string
  citations: SearchHit[]
  grounded: boolean
  degraded: boolean
}

const router = useRouter()

const query = ref('')
const from = ref<Date | null>(null)
const to = ref<Date | null>(null)
const limit = ref(10)

const loading = ref(false)
const error = ref('')
const hits = ref<SearchHit[]>([])
const searched = ref(false)

const asking = ref(false)
const answer = ref('')
const answerHits = ref<SearchHit[]>([])
const degraded = ref(false)

const canSubmit = computed(() => query.value.trim().length > 0)

function ms(value: Date | null): number | undefined {
  return value ? value.getTime() : undefined
}

async function runSearch() {
  if (!canSubmit.value) return
  loading.value = true
  error.value = ''
  answer.value = ''
  degraded.value = false
  try {
    const params = new URLSearchParams({ q: query.value.trim(), limit: String(limit.value) })
    if (from.value) params.set('from', String(from.value.getTime()))
    if (to.value) params.set('to', String(to.value.getTime()))
    hits.value = await request<SearchHit[]>(`/api/search?${params.toString()}`)
    searched.value = true
  } catch (e) {
    error.value = e instanceof Error ? e.message : String(e)
  } finally {
    loading.value = false
  }
}

async function runAsk() {
  if (!canSubmit.value) return
  asking.value = true
  error.value = ''
  try {
    const result = await request<AskAnswer>('/api/ask', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ question: query.value.trim(), limit: 8 })
    })
    answer.value = result.answer
    answerHits.value = result.citations
    degraded.value = result.degraded
  } catch (e) {
    error.value = e instanceof Error ? e.message : String(e)
  } finally {
    asking.value = false
  }
}

function open(hit: SearchHit) {
  // 需求：点击结果"跳到转写对应的那一秒"——即详情页按片段定位并高亮
  router.push({ path: `/meetings/${hit.meetingId}`, query: { seg: hit.chunkId } })
}

function clock(seconds: number): string {
  const s = Math.floor(seconds)
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = s % 60
  const mm = String(m).padStart(2, '0')
  const ss = String(sec).padStart(2, '0')
  return h > 0 ? `${h}:${mm}:${ss}` : `${mm}:${ss}`
}

// 把回答里的 [1] 变成可点击的脚标
const answerParts = computed(() => {
  const text = answer.value
  const parts: { text: string; cite?: number }[] = []
  const pattern = /\[(\d+)\]/g
  let last = 0
  let match: RegExpExecArray | null
  while ((match = pattern.exec(text)) !== null) {
    if (match.index > last) parts.push({ text: text.slice(last, match.index) })
    parts.push({ text: match[1], cite: Number(match[1]) })
    last = match.index + match[0].length
  }
  if (last < text.length) parts.push({ text: text.slice(last) })
  return parts
})

function jumpCitation(n: number) {
  const hit = answerHits.value[n - 1]
  if (hit) open(hit)
}
</script>

<template>
  <section class="page">
    <h2>检索</h2>

    <el-card shadow="never" class="query-card">
      <el-input
        v-model="query"
        placeholder="问点什么，例如：上周灰度发布聊了什么"
        clearable
        size="large"
        @keyup.enter="runSearch"
      >
        <template #append>
          <el-button :loading="loading" :disabled="!canSubmit" @click="runSearch">搜索</el-button>
        </template>
      </el-input>

      <div class="filters">
        <el-date-picker v-model="from" type="datetime" placeholder="时间从（可选）" />
        <el-date-picker v-model="to" type="datetime" placeholder="时间到（可选）" />
        <el-input-number v-model="limit" :min="1" :max="50" />
        <el-button :loading="asking" :disabled="!canSubmit" @click="runAsk">问答</el-button>
        <span class="hint">不选时间就全量检索；时间词（昨天/上周三）也可直接写在问句里</span>
      </div>
    </el-card>

    <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" class="spaced" />

    <el-card v-if="answer" shadow="never" class="spaced answer-card">
      <div class="answer-head">
        <span class="label">回答</span>
        <el-tag v-if="degraded" type="warning" size="small">模型不可用，仅返回相关片段</el-tag>
      </div>
      <p class="answer-text">
        <template v-for="(part, index) in answerParts" :key="index">
          <span v-if="part.cite === undefined">{{ part.text }}</span>
          <sup v-else class="cite" @click="jumpCitation(part.cite)">[{{ part.text }}]</sup>
        </template>
      </p>
      <ol class="cite-list">
        <li v-for="hit in answerHits" :key="hit.chunkId">
          <el-link type="primary" @click="open(hit)">
            {{ hit.meetingTitle }} · {{ clock(hit.startMs / 1000) }}
          </el-link>
        </li>
      </ol>
    </el-card>

    <el-empty
      v-if="searched && !loading && hits.length === 0"
      description="没有找到相关片段，换个说法，或者放宽时间范围"
    />

    <el-card v-for="hit in hits" :key="hit.chunkId" shadow="never" class="hit-card">
      <div class="hit-head">
        <el-link type="primary" class="hit-title" @click="open(hit)">
          {{ hit.meetingTitle }}
        </el-link>
        <span class="hit-time">{{ clock(hit.startMs / 1000) }} – {{ clock(hit.endMs / 1000) }}</span>
        <span class="hit-score">相关度 {{ Math.round(hit.score * 100) }}%</span>
      </div>
      <p class="snippet">{{ hit.snippet }}</p>
    </el-card>
  </section>
</template>

<style scoped>
.page { padding: 8px 4px; }
.query-card { margin-bottom: 16px; }
.filters {
  display: flex;
  gap: 12px;
  align-items: center;
  margin-top: 12px;
  flex-wrap: wrap;
}
.hint { color: var(--el-text-color-secondary); font-size: 12px; }
.spaced { margin-top: 16px; }
.hit-card { margin-bottom: 12px; }
.hit-head { display: flex; align-items: baseline; gap: 12px; }
.hit-title { font-weight: 600; }
.hit-time { color: var(--el-text-color-secondary); font-size: 13px; }
.hit-score { margin-left: auto; color: var(--el-text-color-placeholder); font-size: 12px; }
.snippet { margin: 8px 0 0; line-height: 1.7; }
.answer-head { display: flex; align-items: center; gap: 8px; }
.label { font-weight: 600; }
.answer-text { margin: 8px 0; line-height: 1.8; font-size: 15px; }
.cite { color: var(--el-color-primary); cursor: pointer; margin: 0 1px; }
.cite-list { margin: 8px 0 0; padding-left: 20px; line-height: 1.8; }
</style>
