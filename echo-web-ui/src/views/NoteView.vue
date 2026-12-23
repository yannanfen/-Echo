<script setup lang="ts">
// 笔记页：左边摘要和要点，右边待办。每个要点/待办都带着来源段 id，
// 点一下就跳回原文对应位置——这是"可核对"的产品承诺，不是装饰。
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { request } from '../api/http'

interface Evidence {
  segmentId: string
  startMs: number
  quote: string
}

interface NoteItem {
  text: string
  evidence: Evidence
}

interface ActionItem {
  text: string
  owner: string | null
  dueDate: string | null
  evidence: Evidence
}

interface Note {
  meetingId: string
  summary: string
  keyPoints: NoteItem[]
  todos: ActionItem[]
  version: number
  degraded: boolean
  model: string | null
}

const route = useRoute()
const router = useRouter()
const meetingId = route.params.id as string

const note = ref<Note | null>(null)
const summaryDraft = ref('')
const loading = ref(false)
const saving = ref(false)
const regenerating = ref(false)
const error = ref('')

const dirty = computed(() => note.value !== null && summaryDraft.value !== note.value.summary)

async function load() {
  loading.value = true
  try {
    note.value = await request<Note>(`/api/meetings/${meetingId}/note`)
    summaryDraft.value = note.value.summary
    error.value = ''
  } catch (e) {
    // 还没生成笔记时后端返回 404，这里当成"空态"而不是错误页
    note.value = null
    error.value = e instanceof Error ? e.message : String(e)
  } finally {
    loading.value = false
  }
}

async function save() {
  if (!note.value) return
  saving.value = true
  try {
    const updated = await request<Note>(`/api/meetings/${meetingId}/note`, {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        summary: summaryDraft.value,
        keyPoints: note.value.keyPoints.map((p) => ({ text: p.text, segmentId: p.evidence?.segmentId ?? '' })),
        todos: note.value.todos.map((t) => ({
          text: t.text,
          owner: t.owner,
          dueDate: t.dueDate,
          segmentId: t.evidence?.segmentId ?? ''
        }))
      })
    })
    note.value = updated
    summaryDraft.value = updated.summary
    ElMessage.success('已保存')
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e))
  } finally {
    saving.value = false
  }
}

// 模型恢复后不用重新上传/转写：排一个 SUMMARIZE 任务，然后轮询笔记，直到不再是降级内容
async function regenerate() {
  regenerating.value = true
  try {
    await request<{ jobId: string }>(`/api/meetings/${meetingId}/note/regenerate`, { method: 'POST' })
    ElMessage.success('已提交重新生成，稍候自动刷新')
    for (let i = 0; i < 40; i++) {
      await new Promise((r) => setTimeout(r, 3000))
      try {
        const fresh = await request<Note>(`/api/meetings/${meetingId}/note`)
        if (!fresh.degraded) {
          note.value = fresh
          summaryDraft.value = fresh.summary
          ElMessage.success('笔记已重新生成')
          break
        }
      } catch {
        // 任务还在跑时继续等
      }
    }
  } catch (e) {
    ElMessage.error(e instanceof Error ? e.message : String(e))
  } finally {
    regenerating.value = false
  }
}

function jump(segmentId: string) {
  if (!segmentId) {
    ElMessage.warning('这条没有关联原文')
    return
  }
  router.push({ path: `/meetings/${meetingId}`, query: { seg: segmentId } })
}

onMounted(load)
</script>

<template>
  <section class="page">
    <el-page-header :content="'会议笔记'" @back="$router.push(`/meetings/${meetingId}`)">
      <template #extra>
        <el-button size="small" text :loading="regenerating" @click="regenerate">重新生成</el-button>
        <el-button size="small" text @click="load">重新读取</el-button>
        <el-button size="small" type="primary" :loading="saving" :disabled="!note" @click="save">保存</el-button>
      </template>
    </el-page-header>

    <el-alert
      v-if="note?.degraded"
      type="warning"
      :closable="false"
      show-icon
      title="模型暂不可用，下面是原文摘录，不是摘要"
      description="生成失败时不会报错，也不会丢内容；恢复后重新生成即可覆盖。"
      class="banner"
    />

    <el-skeleton v-if="loading" :rows="6" animated />

    <el-empty
      v-else-if="!note"
      :description="error || '这场会议还没有笔记'"
    >
      <el-button size="small" @click="$router.push(`/meetings/${meetingId}`)">去看原文</el-button>
    </el-empty>

    <div v-else class="grid">
      <el-card class="panel" shadow="never">
        <template #header>
          <div class="panel-head">
            <span>摘要</span>
            <span class="muted">
              v{{ note.version }}
              <template v-if="note.model"> · {{ note.model }}</template>
            </span>
          </div>
        </template>
        <el-input v-model="summaryDraft" type="textarea" :autosize="{ minRows: 4, maxRows: 14 }" />
        <div v-if="dirty" class="dirty">有未保存的修改</div>

        <div class="section">
          <h4>要点 <span class="muted">点条目跳回原文</span></h4>
          <el-empty v-if="!note.keyPoints.length" description="没有要点" :image-size="60" />
          <ul class="points">
            <li v-for="(p, i) in note.keyPoints" :key="i" @click="jump(p.evidence?.segmentId ?? '')">
              <span class="dot">•</span>
              <span>{{ p.text }}</span>
              <span class="jump">原文 →</span>
            </li>
          </ul>
        </div>
      </el-card>

      <el-card class="panel" shadow="never">
        <template #header>
          <div class="panel-head">
            <span>待办</span>
            <span class="muted">{{ note.todos.length }} 项</span>
          </div>
        </template>
        <el-empty v-if="!note.todos.length" description="这场会议没有待办" :image-size="60" />
        <table v-else class="todos">
          <thead>
            <tr>
              <th>事项</th>
              <th>负责人</th>
              <th>截止</th>
              <th></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(t, i) in note.todos" :key="i">
              <td>{{ t.text }}</td>
              <td>{{ t.owner ?? '-' }}</td>
              <td>{{ t.dueDate ?? '-' }}</td>
              <td>
                <el-button link type="primary" size="small" @click="jump(t.evidence?.segmentId ?? '')">
                  原文
                </el-button>
              </td>
            </tr>
          </tbody>
        </table>
      </el-card>
    </div>
  </section>
</template>

<style scoped>
.page {
  padding: 8px 4px;
}
.banner {
  margin: 12px 0;
}
.grid {
  display: grid;
  grid-template-columns: 1.4fr 1fr;
  gap: 16px;
  margin-top: 12px;
}
@media (max-width: 900px) {
  .grid {
    grid-template-columns: 1fr;
  }
}
.panel-head {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
}
.muted {
  color: #909399;
  font-size: 12px;
  font-weight: normal;
}
.dirty {
  color: #e6a23c;
  font-size: 12px;
  margin-top: 6px;
}
.section {
  margin-top: 18px;
}
.section h4 {
  margin: 0 0 8px;
  font-size: 14px;
}
.points {
  list-style: none;
  margin: 0;
  padding: 0;
}
.points li {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 8px 10px;
  border-bottom: 1px dashed #ebeef5;
  cursor: pointer;
  transition: background 0.15s;
}
.points li:hover {
  background: #f5f7fa;
}
.dot {
  color: #409eff;
}
.jump {
  margin-left: auto;
  color: #409eff;
  font-size: 12px;
}
.todos {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
}
.todos th,
.todos td {
  text-align: left;
  padding: 8px 6px;
  border-bottom: 1px solid #f0f2f5;
}
.todos th {
  color: #909399;
  font-weight: normal;
}
</style>
