<script setup lang="ts">
import { computed } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  BookOpen,
  MessageSquare,
  Bookmark,
  MessageCircle,
  LayoutDashboard,
  Files,
  ListChecks,
  Users,
  Settings2,
  ScrollText,
  LogOut,
  UserRound,
  Layers3,
} from 'lucide-vue-next';
import { auth, roleLabel } from './auth';
import { report } from './utils';

const route = useRoute();
const router = useRouter();
const publicPage = computed(() => route.meta.public);
const chatLink = { to: '/chat', text: '智能问答', icon: MessageSquare };
const favoritesLink = { to: '/favorites', text: '我的收藏', icon: Bookmark };
const navigation = computed(() => {
  if (!auth.isAdmin.value)
    return [
      {
        label: '个人空间',
        links: [
          chatLink,
          { to: '/knowledge', text: '知识库', icon: BookOpen },
          favoritesLink,
          { to: '/feedback', text: '我的反馈', icon: MessageCircle },
        ],
      },
    ];
  return [
    {
      label: '业务管理',
      links: [
        { to: '/admin/overview', text: '数据总览', icon: LayoutDashboard },
        { to: '/admin/knowledge', text: '知识管理', icon: Files },
        { to: '/admin/feedback', text: '反馈纠错', icon: MessageCircle },
      ],
    },
    {
      label: '系统管理',
      links: [
        { to: '/admin/tasks', text: '任务与异常', icon: ListChecks },
        { to: '/admin/users', text: '账号管理', icon: Users },
        ...(auth.isSuperAdmin.value
          ? [
              { to: '/admin/settings', text: '模型配置', icon: Settings2 },
              { to: '/admin/logs', text: '操作日志', icon: ScrollText },
            ]
          : []),
      ],
    },
    { label: '个人空间', links: [chatLink, favoritesLink] },
  ];
});

async function logout() {
  try {
    await auth.logout();
  } catch (error) {
    report(error);
  }
  await router.replace('/login');
}
</script>

<template>
  <RouterView v-if="publicPage" />
  <div v-else class="app-shell">
    <aside class="app-sidebar">
      <RouterLink to="/" class="brand" aria-label="智能问答管理系统" title="智能问答管理系统">
        <span class="brand-icon"><Layers3 :size="21" /></span>
        <span class="brand-label">智能问答管理系统</span>
      </RouterLink>
      <div class="navigation-groups">
        <nav
          v-for="group in navigation"
          :key="group.label"
          class="side-nav"
          :aria-label="group.label"
        >
          <div class="nav-caption">{{ group.label }}</div>
          <RouterLink
            v-for="link in group.links"
            :key="link.to"
            :to="link.to"
            :title="link.text"
            :aria-label="link.text"
          >
            <component :is="link.icon" :size="18" />
            <span>{{ link.text }}</span>
          </RouterLink>
        </nav>
      </div>
      <div class="sidebar-bottom">
        <RouterLink to="/profile" class="account-card" aria-label="个人资料">
          <span class="avatar">{{ auth.user.value?.displayName?.slice(0, 1) || 'U' }}</span>
          <span class="account-text">
            <strong>{{ auth.user.value?.displayName }}</strong>
            <small>{{ roleLabel(auth.user.value?.role) }}</small>
          </span>
          <UserRound :size="16" />
        </RouterLink>
        <button class="logout-button" aria-label="退出登录" title="退出登录" @click="logout">
          <LogOut :size="16" />
          <span>退出登录</span>
        </button>
      </div>
    </aside>
    <div class="workspace">
      <header class="topbar">
        <div>
          <span class="breadcrumb">{{ route.meta.admin ? '管理员后台' : '个人空间' }}</span>
          <span class="breadcrumb-divider">/</span>
          <strong>{{ route.meta.title }}</strong>
        </div>
        <span class="role-pill">{{ roleLabel(auth.user.value?.role) }}</span>
      </header>
      <main class="workspace-body" :class="{ 'chat-body': route.path === '/chat' }">
        <RouterView />
      </main>
    </div>
  </div>
</template>
