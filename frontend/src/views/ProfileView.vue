<script setup lang="ts">
import { reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import { ShieldCheck, UserRound } from 'lucide-vue-next';
import { api, patch, post } from '../api';
import { auth, roleLabel } from '../auth';
import { report } from '../utils';
import type { User } from '../types';
const displayName = ref(auth.user.value?.displayName || '');
const password = reactive({ oldPassword: '', newPassword: '', confirmation: '' });
const saving = ref(false);
const changing = ref(false);
const router = useRouter();
async function saveProfile() {
  if (!displayName.value.trim()) return void ElMessage.warning('请输入昵称');
  saving.value = true;
  try {
    await patch('/auth/profile', { displayName: displayName.value.trim() });
    auth.user.value = await api<User>('/auth/me');
    ElMessage.success('资料已保存');
  } catch (error) {
    report(error);
  } finally {
    saving.value = false;
  }
}
async function changePassword() {
  if (
    !password.oldPassword ||
    !password.newPassword ||
    password.newPassword !== password.confirmation
  )
    return void ElMessage.warning('请填写完整密码并确认两次新密码一致');
  changing.value = true;
  try {
    await post('/auth/password', {
      oldPassword: password.oldPassword,
      newPassword: password.newPassword,
    });
    Object.assign(password, { oldPassword: '', newPassword: '', confirmation: '' });
    auth.clear();
    await router.replace('/login');
    ElMessage.success('密码已更新，请重新登录');
  } catch (error) {
    report(error);
  } finally {
    changing.value = false;
  }
}
</script>
<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1>个人资料</h1>
      </div>
    </div>
    <div class="profile-grid">
      <section class="panel profile-panel">
        <div class="panel-heading">
          <h2>
            <UserRound :size="18" />
            基本信息
          </h2>
        </div>
        <div class="panel-body">
          <div class="profile-summary">
            <span class="avatar large">{{ auth.user.value?.displayName?.slice(0, 1) }}</span>
            <div>
              <strong>{{ auth.user.value?.displayName }}</strong>
              <p>{{ roleLabel(auth.user.value?.role) }}</p>
            </div>
          </div>
          <el-form label-position="top" @submit.prevent="saveProfile">
            <el-form-item label="账号">
              <el-input :model-value="auth.user.value?.username" disabled />
            </el-form-item>
            <el-form-item label="昵称">
              <el-input v-model="displayName" maxlength="50" />
            </el-form-item>
            <el-button type="primary" native-type="submit" :loading="saving">保存修改</el-button>
          </el-form>
        </div>
      </section>
      <section class="panel profile-panel">
        <div class="panel-heading">
          <h2>
            <ShieldCheck :size="18" />
            修改密码
          </h2>
        </div>
        <div class="panel-body">
          <el-form label-position="top" @submit.prevent="changePassword">
            <el-form-item label="原密码">
              <el-input
                v-model="password.oldPassword"
                type="password"
                show-password
                autocomplete="current-password"
              />
            </el-form-item>
            <el-form-item label="新密码">
              <el-input
                v-model="password.newPassword"
                type="password"
                show-password
                placeholder="8–72 位密码"
                autocomplete="new-password"
              />
            </el-form-item>
            <el-form-item label="确认新密码">
              <el-input
                v-model="password.confirmation"
                type="password"
                show-password
                autocomplete="new-password"
              />
            </el-form-item>
            <el-button type="primary" native-type="submit" :loading="changing">更新密码</el-button>
          </el-form>
        </div>
      </section>
    </div>
  </div>
</template>
