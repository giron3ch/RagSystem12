<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { RefreshCw, Search } from 'lucide-vue-next';
import { api } from '../api';
import { dateTime, report } from '../utils';
import type { OperationLog } from '../types';
const rows = ref<OperationLog[]>([]);
const loading = ref(false);
const search = ref('');
const action = ref('');
const dates = ref<[string, string] | null>(null);
const page = ref(1);
const actions = computed(() => [...new Set(rows.value.map((item) => item.action))]);
const filtered = computed(() =>
  rows.value.filter(
    (item) =>
      (!action.value || action.value === item.action) &&
      `${item.displayName || item.actorName || item.actorId} ${item.target} ${item.detail}`
        .toLowerCase()
        .includes(search.value.toLowerCase()) &&
      (!dates.value ||
        (item.createdAt.slice(0, 10) >= dates.value[0] &&
          item.createdAt.slice(0, 10) <= dates.value[1])),
  ),
);
async function load() {
  loading.value = true;
  try {
    rows.value = await api<OperationLog[]>('/admin/logs');
  } catch (error) {
    report(error);
  } finally {
    loading.value = false;
  }
}
onMounted(load);
</script>
<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1>操作日志</h1>
      </div>
      <el-button @click="load">
        <RefreshCw :size="15" />
        刷新
      </el-button>
    </div>
    <section class="panel">
      <div class="filter-bar">
        <el-input
          v-model="search"
          class="search-input"
          clearable
          placeholder="搜索操作人或内容"
          @input="page = 1"
        >
          <template #prefix><Search :size="16" /></template>
        </el-input>
        <el-select v-model="action" clearable placeholder="全部操作" @change="page = 1">
          <el-option v-for="item in actions" :key="item" :value="item" />
        </el-select>
        <el-date-picker
          v-model="dates"
          type="daterange"
          value-format="YYYY-MM-DD"
          start-placeholder="开始日期"
          end-placeholder="结束日期"
          @change="page = 1"
        />
      </div>
      <el-table v-loading="loading" :data="filtered.slice((page - 1) * 15, page * 15)">
        <el-table-column label="时间" min-width="165">
          <template #default="{ row }">{{ dateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作人" width="130">
          <template #default="{ row }">
            {{ row.displayName || row.actorName || `用户 #${row.actorId}` }}
          </template>
        </el-table-column>
        <el-table-column prop="action" label="操作" min-width="170" />
        <el-table-column prop="target" label="对象" min-width="160" show-overflow-tooltip />
        <el-table-column prop="detail" label="内容" min-width="260" show-overflow-tooltip />
      </el-table>
      <div class="pagination">
        <el-pagination
          v-model:current-page="page"
          :page-size="15"
          :total="filtered.length"
          layout="total, prev, pager, next"
        />
      </div>
    </section>
  </div>
</template>
