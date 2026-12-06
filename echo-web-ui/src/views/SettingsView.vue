<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { request } from '../api/http'

interface ProviderView {
  name: string
  kind: string
  baseUrl: string
  apiKeyRef: string
  model: string
  priority: number
  costIn: number
  costOut: number
  enabled: boolean
  privacy: string
  state: string
  available: boolean
}

interface ModelsView {
  providers: ProviderView[]
  order: string[]
  budget: { dailyCny: number; spentTodayCny: number; cloudAllowed: boolean }
}

const view = ref<ModelsView | null>(null)
const loading = ref(false)
const error = ref('')
const saving = ref(false)
const testing = ref<Record<string, string>>({})
const status = ref<Record<string, { ok: boolean; latencyMs: number; error?: string }>>({})

async function load() {
  loading.value = true
  error.value = ''
  try {
    view.value = await request<ModelsView>('/api/settings/models')
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    loading.value = false
  }
}

async function save() {
  if (!view.value) return
  saving.value = true
  error.value = ''
  try {
    view.value = await request<ModelsView>('/api/settings/models', {
      method: 'PUT',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(
        view.value.providers.map((p) => ({
          name: p.name,
          kind: p.kind,
          baseUrl: p.baseUrl,
          apiKeyRef: p.apiKeyRef,
          model: p.model,
          priority: p.priority,
          costIn: p.costIn,
          costOut: p.costOut,
          enabled: p.enabled
        }))
      )
    })
  } catch (e) {
    error.value = (e as Error).message
  } finally {
    saving.value = false
  }
}

async function testOne(p: ProviderView) {
  testing.value = { ...testing.value, [p.name]: '测试中…' }
  try {
    const r = await request<{ ok: boolean; latencyMs: number; text: string }>(
      `/api/settings/models/${encodeURIComponent(p.name)}/test`,
      { method: 'POST' }
    )
    testing.value = { ...testing.value, [p.name]: `✓ ${r.latencyMs}ms：${(r.text || '').slice(0, 40)}` }
  } catch (e) {
    testing.value = { ...testing.value, [p.name]: `✗ ${(e as Error).message}` }
  }
}

async function probeAll() {
  error.value = ''
  try {
    status.value = await request<Record<string, { ok: boolean; latencyMs: number; error?: string }>>(
      '/api/settings/models/status'
    )
  } catch (e) {
    error.value = (e as Error).message
  }
}

async function resetBreakers() {
  try {
    await request('/api/settings/models/reset-breakers', { method: 'POST' })
    await load()
  } catch (e) {
    error.value = (e as Error).message
  }
}

onMounted(load)
</script>

<template>
  <section class="page">
    <h2>设置</h2>

    <el-alert v-if="error" :title="error" type="error" show-icon :closable="false" class="gap" />

    <el-card v-if="view" shadow="never" class="gap">
      <template #header>
        <div class="head">
          <span>预算与策略</span>
          <el-button size="small" @click="resetBreakers">重置熔断</el-button>
        </div>
      </template>
      <div class="budget">
        <span>
          日预算 <b>¥{{ view.budget.dailyCny }}</b>，今日已花 <b>¥{{ view.budget.spentTodayCny.toFixed(4) }}</b>
        </span>
        <el-tag :type="view.budget.cloudAllowed ? 'success' : 'warning'" size="small">
          {{ view.budget.cloudAllowed ? '云端可用' : '云端已停用（超预算或未配置）' }}
        </el-tag>
      </div>
      <p class="hint">
        调用顺序：{{ view.order.join(' → ') || '无' }}。顺序规则：本地优先（PREFER_LOCAL 时）→ 单价低 → 优先级数字小；
        熔断打开、预算耗尽的提供方会被跳过。
      </p>
    </el-card>

    <el-card v-if="view" shadow="never" class="gap">
      <template #header>
        <div class="head">
          <span>模型提供方</span>
          <span>
            <el-button size="small" :loading="loading" @click="probeAll">全部测连通</el-button>
            <el-button size="small" type="primary" :loading="saving" @click="save">保存</el-button>
          </span>
        </div>
      </template>

      <el-table :data="view.providers" size="small" style="width: 100%">
        <el-table-column label="名称" width="110">
          <template #default="{ row }">{{ row.name }}</template>
        </el-table-column>
        <el-table-column label="类型" width="90">
          <template #default="{ row }">{{ row.kind }}</template>
        </el-table-column>
        <el-table-column label="地址" min-width="220">
          <template #default="{ row }">
            <el-input v-model="row.baseUrl" size="small" />
          </template>
        </el-table-column>
        <el-table-column label="模型" width="150">
          <template #default="{ row }">
            <el-input v-model="row.model" size="small" />
          </template>
        </el-table-column>
        <el-table-column label="Key 环境变量" width="160">
          <template #default="{ row }">
            <el-input v-model="row.apiKeyRef" size="small" placeholder="DEEPSEEK_API_KEY" />
          </template>
        </el-table-column>
        <el-table-column label="隐私" width="80">
          <template #default="{ row }">
            <el-tag size="small" :type="row.privacy === 'LOCAL' ? 'success' : 'info'">{{ row.privacy }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="熔断" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'CLOSED' ? 'success' : 'danger'">{{ row.state }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="单价(¥/1k)" width="110">
          <template #default="{ row }">
            <el-input-number v-model="row.costIn" :step="0.001" :precision="4" size="small" controls-position="right" />
          </template>
        </el-table-column>
        <el-table-column label="启用" width="70">
          <template #default="{ row }">
            <el-switch v-model="row.enabled" />
          </template>
        </el-table-column>
        <el-table-column label="测试" min-width="200">
          <template #default="{ row }">
            <el-button size="small" text @click="testOne(row)">测一下</el-button>
            <span class="mono">{{ testing[row.name] || (status[row.name] ? `${status[row.name].latencyMs}ms` : '') }}</span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </section>
</template>

<style scoped>
.page { padding: 8px 4px; }
.gap { margin-bottom: 14px; }
.head { display: flex; align-items: center; justify-content: space-between; }
.budget { display: flex; align-items: center; gap: 12px; }
.hint { color: #888; font-size: 13px; margin: 10px 0 0; line-height: 1.6; }
.mono { font-family: Consolas, monospace; font-size: 12px; color: #555; margin-left: 6px; }
</style>
