<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { RefreshCw, ListChecks } from 'lucide-vue-next';
import { api, patch, post } from '../api';
import { dateTime, report } from '../utils';
import type { IndexTask, SystemError } from '../types';
import StatusBadge from '../components/StatusBadge.vue';
const tasks = ref<IndexTask[]>([]);
const errors = ref<SystemError[]>([]);
const tab = ref('tasks');
const state = ref('');
const page = ref(1);
const errorPage = ref(1);
const loading = ref(false);
const retrying = ref<number | null>(null);
const unresolvedOnly = ref(true);
const filtered = computed(() =>
  tasks.value.filter((item) => !state.value || item.status === state.value),
);
const filteredErrors = computed(() =>
  errors.value.filter((item) => !unresolvedOnly.value || !item.resolved),
);
let timer: ReturnType<typeof setInterval> | undefined;
async function load(silent = false) {
  if (!silent) loading.value = true;
  try {
    [tasks.value, errors.value] = await Promise.all([
      api<IndexTask[]>('/index-tasks'),
      api<SystemError[]>('/admin/errors'),
    ]);
  } catch (error) {
    if (!silent) report(error);
  } finally {
    loading.value = false;
  }
}
async function retry(item: IndexTask) {
  retrying.value = item.id;
  try {
    await post(`/versions/${item.versionId}/index`);
    ElMessage.success('索引任务已提交');
    await load();
  } catch (error) {
    report(error);
  } finally {
    retrying.value = null;
  }
}
async function resolve(item: SystemError) {
  try {
    await patch(`/admin/errors/${item.id}`, { resolved: true });
    item.resolved = true;
    ElMessage.success('已标记处理');
  } catch (error) {
    report(error);
  }
}
onMounted(() => {
  void load();
  timer = setInterval(() => {
    if (tasks.value.some((item) => ['PENDING', 'RUNNING'].includes(item.status))) void load(true);
  }, 4000);
});
onBeforeUnmount(() => clearInterval(timer));
</script>
<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1>任务与异常</h1>
      </div>
      <el-button @click="load()">
        <RefreshCw :size="15" />
        刷新
      </el-button>
    </div>
    <section class="panel">
      <el-tabs v-model="tab" class="panel-tabs">
        <el-tab-pane label="索引任务" name="tasks">
          <div class="filter-bar">
            <el-select v-model="state" clearable placeholder="全部状态" @change="page = 1">
              <el-option label="等待处理" value="PENDING" />
              <el-option label="执行中" value="RUNNING" />
              <el-option label="已完成" value="SUCCESS" />
              <el-option label="失败" value="FAILED" />
            </el-select>
            <span class="muted">{{ filtered.length }} 个任务</span>
          </div>
          <el-table v-loading="loading" :data="filtered.slice((page - 1) * 10, page * 10)">
            <el-table-column type="expand">
              <template #default="{ row }">
                <div class="table-expanded">
                  <p>
                    开始时间：{{ dateTime(row.startedAt) }}　完成时间：{{
                      dateTime(row.completedAt)
                    }}
                  </p>
                  <p v-if="row.errorMessage" class="danger-text">{{ row.errorMessage }}</p>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="id" label="任务编号" width="100" />
            <el-table-column label="关联文档" min-width="220">
              <template #default="{ row }">
                {{ row.documentTitle || row.title || `版本 #${row.versionId}` }}
              </template>
            </el-table-column>
            <el-table-column label="状态" width="120">
              <template #default="{ row }"><StatusBadge :status="row.status" /></template>
            </el-table-column>
            <el-table-column prop="chunkCount" label="片段数" width="90" />
            <el-table-column label="创建时间" min-width="160">
              <template #default="{ row }">{{ dateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="100">
              <template #default="{ row }">
                <el-button
                  v-if="row.status === 'FAILED'"
                  link
                  type="primary"
                  :loading="retrying === row.id"
                  @click="retry(row)"
                >
                  重试
                </el-button>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
            <template #empty>
              <div class="table-empty">
                <ListChecks :size="30" />
                <span>暂无索引任务</span>
              </div>
            </template>
          </el-table>
          <div class="pagination">
            <el-pagination
              v-model:current-page="page"
              :page-size="10"
              :total="filtered.length"
              layout="total, prev, pager, next"
            />
          </div>
        </el-tab-pane>
        <el-tab-pane label="系统异常" name="errors">
          <div class="filter-bar">
            <el-checkbox v-model="unresolvedOnly" @change="errorPage = 1">仅显示未处理</el-checkbox>
            <span class="muted">{{ filteredErrors.length }} 条异常</span>
          </div>
          <el-table
            v-loading="loading"
            :data="filteredErrors.slice((errorPage - 1) * 10, errorPage * 10)"
          >
            <el-table-column prop="category" label="类别" width="140" />
            <el-table-column
              prop="message"
              label="错误信息"
              min-width="300"
              show-overflow-tooltip
            />
            <el-table-column label="记录时间" min-width="165">
              <template #default="{ row }">{{ dateTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }">
                <StatusBadge :status="row.resolved ? 'COMPLETED' : 'FAILED'" />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="110">
              <template #default="{ row }">
                <el-button v-if="!row.resolved" link type="primary" @click="resolve(row)">
                  标记已处理
                </el-button>
              </template>
            </el-table-column>
          </el-table>
          <div class="pagination">
            <el-pagination
              v-model:current-page="errorPage"
              :page-size="10"
              :total="filteredErrors.length"
              layout="total, prev, pager, next"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </section>
  </div>
</template>
