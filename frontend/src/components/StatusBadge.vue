<script setup lang="ts">
import { computed } from 'vue';
import { statusLabels } from '../utils';
const props = defineProps<{ status: string }>();
const kind = computed(() => {
  if (['PUBLISHED', 'SUCCESS', 'COMPLETED', 'ACTIVE'].includes(props.status)) return 'good';
  if (['ERROR', 'FAILED', 'REJECTED', 'DISABLED'].includes(props.status)) return 'bad';
  if (['PROCESSING', 'RUNNING', 'VERIFYING'].includes(props.status)) return 'working';
  return 'neutral';
});
</script>
<template>
  <span class="status-badge" :class="kind">
    <i />
    {{ statusLabels[status] || status }}
  </span>
</template>
