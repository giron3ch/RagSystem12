import { computed, ref } from 'vue';
import { api, post } from './api';
import type { User } from './types';

const user = ref<User | null>(null);
let restored = false;

export const auth = {
  user,
  isAdmin: computed(() => user.value?.role === 'ADMIN' || user.value?.role === 'SUPER_ADMIN'),
  isSuperAdmin: computed(() => user.value?.role === 'SUPER_ADMIN'),
  async restore() {
    if (restored) return;
    restored = true;
    if (!sessionStorage.getItem('rag-token')) return;
    try {
      user.value = await api<User>('/auth/me');
    } catch {
      this.clear();
    }
  },
  async login(username: string, password: string) {
    const result = await post<{ token: string; user: User }>('/auth/login', { username, password });
    sessionStorage.setItem('rag-token', result.token);
    user.value = result.user;
    restored = true;
  },
  async logout() {
    try {
      await post('/auth/logout');
    } finally {
      this.clear();
    }
  },
  clear() {
    sessionStorage.removeItem('rag-token');
    user.value = null;
    restored = true;
  },
};

const roleLabels: Record<string, string> = {
  USER: '普通用户',
  ADMIN: '管理员',
  SUPER_ADMIN: '超级管理员',
};
export const roleLabel = (role?: string) => roleLabels[role || ''] || '';
