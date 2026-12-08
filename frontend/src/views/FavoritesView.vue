<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { Bookmark, ExternalLink, Flag, Quote, Search } from 'lucide-vue-next';
import { computed } from 'vue';
import { useRouter } from 'vue-router';
import { api, remove } from '../api';
import { dateTime, report } from '../utils';
import type { ChatMessage, Citation } from '../types';
import CitationPanel from '../components/CitationPanel.vue';
import FeedbackDialog from '../components/FeedbackDialog.vue';
import StatusBadge from '../components/StatusBadge.vue';
const router = useRouter();
const items = ref<ChatMessage[]>([]);
const loading = ref(false);
const search = ref('');
const citation = ref<Citation | null>(null);
const sourceOpen = ref(false);
const feedbackOpen = ref(false);
const feedbackId = ref<number | null>(null);
const filtered = computed(() =>
  items.value.filter((item) => item.content.toLowerCase().includes(search.value.toLowerCase())),
);
async function load() {
  loading.value = true;
  try {
    items.value = await api<ChatMessage[]>('/favorites');
  } catch (error) {
    report(error);
  } finally {
    loading.value = false;
  }
}
async function unfavorite(item: ChatMessage) {
  try {
    await remove(`/favorites/${item.messageId || item.id}`);
    items.value = items.value.filter((row) => row !== item);
  } catch (error) {
    report(error);
  }
}
async function source(item: Citation) {
  try {
    citation.value = await api<Citation>(`/citations/${item.id}`);
    sourceOpen.value = true;
  } catch (error) {
    report(error);
  }
}
onMounted(load);
</script>
<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1>我的收藏</h1>
      </div>
      <span class="muted">{{ items.length }} 条回答</span>
    </div>
    <div class="filter-bar standalone">
      <el-input v-model="search" clearable placeholder="搜索收藏内容" class="search-input">
        <template #prefix><Search :size="16" /></template>
      </el-input>
    </div>
    <div v-loading="loading" class="favorite-grid">
      <article v-for="item in filtered" :key="item.messageId || item.id" class="favorite-card">
        <div class="favorite-top">
          <Quote :size="20" />
          <StatusBadge v-if="item.status !== 'SUCCESS'" :status="item.status" />
          <span>{{ dateTime(item.createdAt) }}</span>
        </div>
        <p class="favorite-content">{{ item.content }}</p>
        <div class="source-chips">
          <button
            v-for="reference in item.citations"
            :key="reference.id"
            @click="source(reference)"
          >
            {{ reference.label }}. {{ reference.title }}
          </button>
        </div>
        <div class="favorite-actions">
          <el-button
            link
            type="primary"
            @click="router.push({ path: '/chat', query: { conversation: item.conversationId } })"
          >
            <ExternalLink :size="14" />
            查看会话
          </el-button>
          <div>
            <button
              class="icon-button"
              aria-label="反馈回答"
              @click="
                feedbackId = item.messageId || item.id;
                feedbackOpen = true;
              "
            >
              <Flag :size="16" />
            </button>
            <button class="icon-button active" aria-label="取消收藏" @click="unfavorite(item)">
              <Bookmark :size="16" fill="currentColor" />
            </button>
          </div>
        </div>
      </article>
      <el-empty v-if="!filtered.length && !loading" description="暂无收藏" />
    </div>
    <el-drawer v-model="sourceOpen" title="来源引用" size="420px">
      <CitationPanel :citation="citation" />
    </el-drawer>
    <FeedbackDialog v-model="feedbackOpen" :message-id="feedbackId" />
  </div>
</template>
