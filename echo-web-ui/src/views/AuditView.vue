<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { request } from '../api/http'

interface AuditEvent {
  id: string
  action: string
  targetId: string | null
  provider: string | null
  model: string | null
  inTokens: number
  outTokens: number
  cost: number
  latencyMs: number
  ok: boolean
  error: string | null
  traceId: string | null
  createdAtMs: number
}

interface AuditPage {
  items: AuditEvent[]
  total: number
  page: number
  pageSize: number
  dropped: number
  written: number
}

interface Summary {
  day: string
  totalCost: number
  calls: number
  failures: number
  failureRate: number
  byModel: Record<string, number>
  dropped: number
  written: number
}

const today = new Date().toISOString().slice(0, 10)
const date = ref(today)
const page = ref(0)
const action = ref('')
const onlyFailed = ref(false)
const data = ref<AuditPage | null>(null)
const summary = ref<Summary | null>(null)
const error = ref('')

const modelRows = computed(() => Object.entries(summary.value?.byModel ?? {}).map(([model, cost]) => ({ model, cost })))

async function load() {
  error.value = ''
  const params = new URLSearchParams({ date: date.value, page: String(page.value) })
  if (action.value) params.set('action', action.value)
  if (onlyFailed.value) params.set('ok', 'false')
  try {
    data.value = await request<AuditPage>(`/api/audit?${params.toString()}`)
    summary.value = await request<Summary>(`/api/audit/summary?date=${date.value}`)
  } catch (e) {
    error.value = (e as Error).message
  }
}

function time(ms: number) {
  return new Date(ms).toLocaleTimeString('zh-CN', { hour12: false })
}

function money(v: number) {
  return `¥${v.toFixed(4)}`
}

function exportCsv() {
  window.open(`/api/audit/export.csv?date=${date.value}`, '_blank')
}

onMounted(load)
</script>

<template>
  <section class="page">
    <h2>成本与审计</h2>

    <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" class="gap" />

    <el-card shadow="never" class="gap">
      <div class="filters">
        <el-date-picker v-model="date" type="date" value-format="YYYY-MM-DD" size="small" @change="page = 0; load()" />
        <el-select v-model="action" size="small" clearable placeholder="全部动作" style="width: 160px" @change="page = 0; load()">
          <el-option label="模型调用" value="LLM" />
          <el-option label="转写作业" value="JOB.TRANSCRIBE" />
          <el-option label="笔记作业" value="JOB.SUMMARIZE" />
          <el-option label="归档作业" value="JOB.ARCHIVE" />
          <el-option label="索引作业" value="JOB.INDEX" />
        </el-select>
        <el-checkbox v-model="onlyFailed" label="只看失败" @change="page = 0; load()" />
        <el-button size="small" @click="exportCsv">导出 CSV</el-button>
      </div>

      <el-row v-if="summary" :gutter="16" class="stats">
        <el-col :span="6">
          <div class="stat"><div class="label">当日花费</div><div class="value">{{ money(summary.totalCost) }}</div></div>
        </el-col>
        <el-col :span="6">
          <div class="stat"><div class="label">模型调用</div><div class="value">{{ summary.calls }}</div></div>
        </el-col>
        <el-col :span="6">
          <div class="stat"><div class="label">失败率</div><div class="value">{{ (summary.failureRate * 100).toFixed(1) }}%</div></div>
        </el-col>
        <el-col :span="6">
          <div class="stat">
            <div class="label">写入 / 丢弃</div>
            <div class="value">{{ summary.written }} / {{ summary.dropped }}</div>
          </div>
        </el-col>
      </el-row>

      <el-table v-if="modelRows.length" :data="modelRows" size="small" class="gap">
        <el-table-column prop="model" label="模型" />
        <el-table-column label="花费" width="140">
          <template #default="{ row }">{{ money(row.cost) }}</template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card shadow="never">
      <el-table :data="data?.items ?? []" size="small" style="width: 100%">
        <el-table-column label="时间" width="100">
          <template #default="{ row }">{{ time(row.createdAtMs) }}</template>
        </el-table-column>
        <el-table-column prop="action" label="动作" width="150" />
        <el-table-column label="模型" width="150">
          <template #default="{ row }">{{ row.model || row.provider || '-' }}</template>
        </el-table-column>
        <el-table-column label="token(入/出)" width="120">
          <template #default="{ row }">{{ row.inTokens }} / {{ row.outTokens }}</template>
        </el-table-column>
        <el-table-column label="花费" width="100">
          <template #default="{ row }">{{ money(row.cost) }}</template>
        </el-table-column>
        <el-table-column label="耗时" width="90">
          <template #default="{ row }">{{ row.latencyMs }}ms</template>
        </el-table-column>
        <el-table-column label="结果" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.ok ? 'success' : 'danger'">{{ row.ok ? '成功' : '失败' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="错误" min-width="180">
          <template #default="{ row }"><span class="err">{{ row.error || '' }}</span></template>
        </el-table-column>
      </el-table>

      <el-pagination
        class="pager"
        layout="prev, pager, next, total"
        :total="data?.total ?? 0"
        :page-size="data?.pageSize ?? 100"
        :current-page="page + 1"
        @current-change="(p: number) => { page = p - 1; load() }"
      />
    </el-card>
  </section>
</template>

<style scoped>
.page { padding: 8px 4px; }
.gap { margin-bottom: 14px; }
.filters { display: flex; align-items: center; gap: 10px; margin-bottom: 12px; }
.stats .stat { background: #fafafa; border-radius: 6px; padding: 10px 12px; }
.stats .label { color: #888; font-size: 12px; }
.stats .value { font-size: 20px; font-weight: 600; margin-top: 4px; }
.err { color: #c45656; font-size: 12px; }
.pager { margin-top: 12px; justify-content: flex-end; display: flex; }
</style>
