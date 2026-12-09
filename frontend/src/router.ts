import { createRouter, createWebHistory } from 'vue-router';
import { auth } from './auth';

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', component: () => import('./views/LoginView.vue'), meta: { public: true } },
    { path: '/', component: () => import('./views/ChatView.vue') },
    { path: '/chat', component: () => import('./views/ChatView.vue'), meta: { title: '智能问答' } },
    {
      path: '/knowledge',
      component: () => import('./views/KnowledgeView.vue'),
      meta: { title: '知识库' },
    },
    {
      path: '/favorites',
      component: () => import('./views/FavoritesView.vue'),
      meta: { title: '我的收藏' },
    },
    {
      path: '/feedback',
      component: () => import('./views/FeedbackView.vue'),
      meta: { title: '我的反馈' },
    },
    {
      path: '/profile',
      component: () => import('./views/ProfileView.vue'),
      meta: { title: '个人资料' },
    },
    {
      path: '/admin',
      meta: { admin: true },
      children: [
        { path: '', redirect: '/admin/overview' },
        {
          path: 'overview',
          component: () => import('./views/OverviewView.vue'),
          meta: { title: '数据总览' },
        },
        {
          path: 'knowledge',
          component: () => import('./views/KnowledgeView.vue'),
          meta: { title: '知识管理' },
        },
        {
          path: 'feedback',
          component: () => import('./views/FeedbackView.vue'),
          meta: { title: '反馈纠错' },
        },
        {
          path: 'tasks',
          component: () => import('./views/TasksView.vue'),
          meta: { title: '任务与异常' },
        },
        {
          path: 'users',
          component: () => import('./views/UsersView.vue'),
          meta: { title: '账号管理' },
        },
        {
          path: 'settings',
          component: () => import('./views/SettingsView.vue'),
          meta: { superAdmin: true, title: '模型配置' },
        },
        {
          path: 'logs',
          component: () => import('./views/LogsView.vue'),
          meta: { superAdmin: true, title: '操作日志' },
        },
      ],
    },
    {
      path: '/403',
      component: () => import('./views/ForbiddenView.vue'),
      meta: { title: '无权访问' },
    },
    { path: '/:pathMatch(.*)*', redirect: '/' },
  ],
});

router.beforeEach(async (to) => {
  await auth.restore();
  if (!to.meta.public && !auth.user.value)
    return { path: '/login', query: { redirect: to.fullPath } };
  if (to.path === '/') return auth.isAdmin.value ? '/admin' : '/chat';
  if (to.path === '/login' && auth.user.value) return '/';
  if (to.meta.superAdmin && !auth.isSuperAdmin.value) return '/403';
  if (to.meta.admin && !auth.isAdmin.value) return '/403';
  document.title = to.meta.title
    ? `${String(to.meta.title)} · 智能问答管理系统`
    : '智能问答管理系统';
});
