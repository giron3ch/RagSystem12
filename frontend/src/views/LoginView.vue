<script setup lang="ts">
import { reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ArrowRight, BookOpen, Layers3, Quote, Sparkles } from 'lucide-vue-next';
import { ElMessage } from 'element-plus';
import { auth } from '../auth';
import { post } from '../api';
import { report } from '../utils';

const router = useRouter();
const registering = ref(false);
const busy = ref(false);
const form = reactive({ username: '', password: '', displayName: '', confirmPassword: '' });
async function submit() {
  if (!form.username.trim() || !form.password) return void ElMessage.warning('请填写账号和密码');
  if (registering.value && (!form.displayName.trim() || form.password !== form.confirmPassword))
    return void ElMessage.warning('请填写昵称并确认两次密码一致');
  busy.value = true;
  try {
    if (registering.value)
      await post('/auth/register', {
        username: form.username.trim(),
        password: form.password,
        displayName: form.displayName.trim(),
      });
    await auth.login(form.username.trim(), form.password);
    await router.replace(auth.isAdmin.value ? '/admin/overview' : '/chat');
  } catch (error) {
    report(error);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <div class="login-page">
    <section class="login-art">
      <div class="brand">
        <span class="brand-icon"><Layers3 :size="23" /></span>
        <span>智能问答管理系统</span>
      </div>
      <div class="knowledge-art">
        <div class="art-orbit orbit-one" />
        <div class="art-orbit orbit-two" />
        <div class="art-card art-back">
          <BookOpen :size="27" />
          <div class="visual-line long" />
          <div class="visual-line" />
          <div class="visual-line short" />
        </div>
        <div class="art-card art-front">
          <span class="art-spark"><Sparkles :size="25" /></span>
          <div class="visual-line long" />
          <div class="visual-line" />
          <div class="visual-line long" />
          <div class="art-source">
            <Quote :size="16" />
            <span>来源已关联</span>
          </div>
        </div>
        <span class="art-dot dot-one" />
        <span class="art-dot dot-two" />
      </div>
    </section>
    <section class="login-form-side">
      <form class="login-form" @submit.prevent="submit">
        <h1>{{ registering ? '创建账号' : '登录' }}</h1>

        <label for="username">账号</label>
        <el-input
          id="username"
          v-model="form.username"
          size="large"
          placeholder="请输入账号"
          autocomplete="username"
          maxlength="32"
        />
        <template v-if="registering">
          <label for="nickname">昵称</label>
          <el-input
            id="nickname"
            v-model="form.displayName"
            size="large"
            placeholder="请输入昵称"
            maxlength="50"
            autocomplete="nickname"
          />
        </template>
        <label for="password">密码</label>
        <el-input
          id="password"
          v-model="form.password"
          size="large"
          type="password"
          show-password
          :placeholder="registering ? '8–72 位密码' : '请输入密码'"
          :autocomplete="registering ? 'new-password' : 'current-password'"
        />
        <template v-if="registering">
          <label for="confirm-password">确认密码</label>
          <el-input
            id="confirm-password"
            v-model="form.confirmPassword"
            size="large"
            type="password"
            show-password
            placeholder="再次输入密码"
            autocomplete="new-password"
          />
        </template>
        <el-button
          type="primary"
          size="large"
          native-type="submit"
          class="login-submit"
          :loading="busy"
        >
          {{ registering ? '注册并登录' : '登录' }}
          <ArrowRight :size="17" />
        </el-button>
        <div class="login-switch">
          {{ registering ? '已有账号？' : '还没有账号？' }}
          <button type="button" @click="registering = !registering">
            {{ registering ? '登录' : '立即注册' }}
          </button>
        </div>
      </form>
    </section>
  </div>
</template>
