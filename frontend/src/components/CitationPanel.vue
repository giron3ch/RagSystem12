<script setup lang="ts">
import { FileText, Quote } from 'lucide-vue-next';
import type { Citation } from '../types';
defineProps<{ citation: Citation | null; loading?: boolean }>();
</script>
<template>
  <div class="citation-panel" v-loading="loading">
    <div class="section-label">
      <Quote :size="17" />
      来源引用
    </div>
    <template v-if="citation">
      <div class="source-title">
        <FileText :size="21" />
        <h3>{{ citation.title }}</h3>
      </div>
      <div class="source-meta">
        <span>v{{ citation.versionNo }}</span>
        <span>{{ citation.positionLabel }}</span>
      </div>
      <div class="source-content">{{ citation.content }}</div>
    </template>
    <div v-else class="source-empty">
      <FileText :size="38" :stroke-width="1.3" />
      <p>点击回答中的引用查看原文</p>
    </div>
  </div>
</template>
