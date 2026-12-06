<script setup lang="ts">
import { useRoute } from 'vue-router'

const route = useRoute()

const nav = [
  { path: '/upload', label: '上传' },
  { path: '/search', label: '检索' },
  { path: '/archives', label: '归档' },
  { path: '/settings', label: '设置' },
  { path: '/audit', label: '成本' }
]
</script>

<template>
  <el-container class="app-shell">
    <el-header class="app-header">
      <span class="brand">回声 Echo</span>
      <el-menu mode="horizontal" :default-active="'/' + route.path.split('/')[1]" router>
        <el-menu-item v-for="item in nav" :key="item.path" :index="item.path">
          {{ item.label }}
        </el-menu-item>
      </el-menu>
    </el-header>
    <el-main>
      <router-view />
    </el-main>
  </el-container>
</template>

<style>
.app-shell {
  min-height: 100vh;
}
.app-header {
  display: flex;
  align-items: center;
  gap: 24px;
  border-bottom: 1px solid var(--el-border-color-light);
}
.brand {
  font-weight: 700;
  font-size: 18px;
  white-space: nowrap;
}
</style>
