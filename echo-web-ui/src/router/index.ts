import { createRouter, createWebHashHistory } from 'vue-router'

// 用 hash 路由：生产期由 Spring Boot 直接托管静态文件，不需要服务端 fallback 配置
export const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    { path: '/', redirect: '/upload' },
    { path: '/upload', name: 'upload', component: () => import('../views/UploadView.vue') },
    { path: '/meetings/:id', name: 'meeting', component: () => import('../views/MeetingView.vue') },
    { path: '/notes/:id', name: 'note', component: () => import('../views/NoteView.vue') },
    { path: '/search', name: 'search', component: () => import('../views/SearchView.vue') },
    { path: '/archives', name: 'archive', component: () => import('../views/ArchiveView.vue') },
    { path: '/settings', name: 'settings', component: () => import('../views/SettingsView.vue') },
    { path: '/audit', name: 'audit', component: () => import('../views/AuditView.vue') }
  ]
})
