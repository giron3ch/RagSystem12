<script setup lang="ts">
import { onMounted, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { Braces, Save, SlidersHorizontal, Sparkles } from 'lucide-vue-next';
import { api, put } from '../api';
import { report } from '../utils';
import type { ModelSettings } from '../types';
const form = ref<ModelSettings | null>(null);
const loading = ref(false);
const saving = ref(false);
async function load() {
  loading.value = true;
  try {
    form.value = await api<ModelSettings>('/admin/settings');
  } catch (error) {
    report(error);
  } finally {
    loading.value = false;
  }
}
async function save() {
  if (!form.value) return;
  saving.value = true;
  try {
    await put('/admin/settings', form.value);
    await load();
    ElMessage.success('配置已保存');
  } catch (error) {
    report(error);
  } finally {
    saving.value = false;
  }
}
watch(
  () => form.value?.chunkSize,
  (size) => {
    if (form.value && size && form.value.chunkOverlap > Math.min(300, Math.floor(size / 4)))
      form.value.chunkOverlap = Math.min(300, Math.floor(size / 4));
  },
);
onMounted(load);
</script>
<template>
  <div v-loading="loading" class="page settings-page">
    <div class="page-header">
      <div>
        <h1>模型与检索配置</h1>
      </div>
      <el-button type="primary" :loading="saving" :disabled="!form" @click="save">
        <Save :size="16" />
        保存配置
      </el-button>
    </div>
    <template v-if="form">
      <div class="settings-grid">
        <section class="panel">
          <div class="panel-heading">
            <h2>
              <Sparkles :size="18" />
              回答模型
            </h2>
            <span class="status-badge" :class="form.chatConfigured ? 'good' : 'neutral'">
              <i />
              {{ form.chatConfigured ? '已配置密钥' : '未配置密钥' }}
            </span>
          </div>
          <el-form class="panel-body" label-position="top">
            <el-form-item label="API 地址">
              <el-input v-model="form.chatBaseUrl" placeholder="https://api.example.com/v1" />
            </el-form-item>
            <el-form-item label="模型名称">
              <el-input v-model="form.chatModel" placeholder="模型 ID" />
            </el-form-item>
            <div class="form-columns">
              <el-form-item label="生成温度">
                <el-input-number
                  v-model="form.temperature"
                  :min="0"
                  :max="2"
                  :step="0.1"
                  :precision="1"
                />
              </el-form-item>
              <el-form-item label="最大输出 Token">
                <el-input-number v-model="form.maxTokens" :min="128" :max="8192" :step="128" />
              </el-form-item>
            </div>
          </el-form>
        </section>
        <section class="panel">
          <div class="panel-heading">
            <h2>
              <Braces :size="18" />
              向量模型
            </h2>
            <span class="status-badge" :class="form.embeddingConfigured ? 'good' : 'neutral'">
              <i />
              {{ form.embeddingConfigured ? '已配置密钥' : '未配置密钥' }}
            </span>
          </div>
          <el-form class="panel-body" label-position="top">
            <el-form-item label="API 地址">
              <el-input v-model="form.embeddingBaseUrl" placeholder="https://api.example.com/v1" />
            </el-form-item>
            <el-form-item label="模型名称">
              <el-input v-model="form.embeddingModel" placeholder="Embedding 模型 ID" />
            </el-form-item>
            <el-form-item label="向量维度">
              <el-input-number v-model="form.embeddingDimensions" :min="1" :max="1024" />
            </el-form-item>
          </el-form>
        </section>
      </div>
      <section class="panel retrieval-panel">
        <div class="panel-heading">
          <h2>
            <SlidersHorizontal :size="18" />
            检索与切分
          </h2>
        </div>
        <el-form label-position="top" class="panel-body form-columns four">
          <el-form-item label="返回片段数 Top-K">
            <el-input-number v-model="form.topK" :min="1" :max="12" />
          </el-form-item>
          <el-form-item label="相似度阈值">
            <el-input-number
              v-model="form.similarityThreshold"
              :min="0"
              :max="1"
              :step="0.05"
              :precision="2"
            />
          </el-form-item>
          <el-form-item label="片段长度（字）">
            <el-input-number v-model="form.chunkSize" :min="150" :max="2000" :step="50" />
          </el-form-item>
          <el-form-item label="重叠长度（字）">
            <el-input-number
              v-model="form.chunkOverlap"
              :min="0"
              :max="Math.min(300, Math.floor(form.chunkSize / 4))"
              :step="10"
            />
          </el-form-item>
        </el-form>
      </section>
      <p class="settings-note">
        API 密钥通过服务端环境变量配置。切分与向量模型调整后，对相应文档重新构建索引。
      </p>
    </template>
  </div>
</template>
