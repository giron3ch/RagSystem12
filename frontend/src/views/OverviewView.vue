<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import type { EChartsOption } from 'echarts';
import { graphic } from 'echarts/core';
import {
  Files,
  MessageSquare,
  MessageSquareWarning,
  RefreshCw,
  Users,
  ArrowUpRight,
  Clock3,
} from 'lucide-vue-next';
import { api } from '../api';
import { report } from '../utils';
import type { Statistics } from '../types';
import ChartPanel from '../components/ChartPanel.vue';
const data = ref<Statistics | null>(null);
const days = ref(7);
const loading = ref(false);
let latestRequest = 0;
async function load() {
  const request = ++latestRequest;
  loading.value = true;
  try {
    const result = await api<Statistics>(`/admin/stats?days=${days.value}`);
    if (request === latestRequest) data.value = result;
  } catch (error) {
    if (request === latestRequest) report(error);
  } finally {
    if (request === latestRequest) loading.value = false;
  }
}
watch(days, load);
onMounted(load);
const metrics = computed(() => [
  {
    label: '问答总量',
    value: data.value?.totalQuestions || 0,
    icon: MessageSquare,
    color: 'blue',
    target: '/chat',
  },
  {
    label: '知识文档',
    value: data.value?.documentCount || 0,
    icon: Files,
    color: 'purple',
    target: '/admin/knowledge',
  },
  {
    label: '用户总数',
    value: data.value?.userCount || 0,
    icon: Users,
    color: 'green',
    target: '/admin/users',
  },
  {
    label: '待处理反馈',
    value: data.value?.pendingFeedback || 0,
    icon: MessageSquareWarning,
    color: 'orange',
    target: '/admin/feedback',
  },
]);
const trend = computed<EChartsOption>(() => ({
  color: ['#4263e9'],
  tooltip: { trigger: 'axis' },
  grid: { left: 40, right: 25, top: 28, bottom: 30 },
  xAxis: {
    type: 'category',
    boundaryGap: false,
    data: data.value?.trend.map((item) => item.date.slice(5)) || [],
    axisLine: { lineStyle: { color: '#e4e9f2' } },
    axisLabel: { color: '#8490a5' },
    axisTick: { show: false },
  },
  yAxis: {
    type: 'value',
    minInterval: 1,
    axisLabel: { color: '#8490a5' },
    splitLine: { lineStyle: { color: '#f0f3f8' } },
  },
  series: [
    {
      name: '问答量',
      type: 'line',
      smooth: true,
      symbolSize: 7,
      data: data.value?.trend.map((item) => item.total) || [],
      lineStyle: { width: 3 },
      areaStyle: {
        color: new graphic.LinearGradient(0, 0, 0, 1, [
          { offset: 0, color: 'rgba(66,99,233,0.17)' },
          { offset: 1, color: 'rgba(66,99,233,0.01)' },
        ]),
      },
    },
  ],
}));
const answers = computed<EChartsOption>(() => ({
  color: ['#4263e9', '#91a4f5', '#e9b45e', '#e8737e', '#8b95a4'],
  tooltip: { trigger: 'item' },
  legend: { bottom: 0, icon: 'circle', itemWidth: 8, textStyle: { color: '#78859a' } },
  series: [
    {
      type: 'pie',
      radius: ['53%', '73%'],
      center: ['50%', '43%'],
      label: { show: false },
      itemStyle: { borderColor: '#fff', borderWidth: 4, borderRadius: 6 },
      data: [
        { name: '正常回答', value: data.value?.successCount || 0 },
        { name: '参考原文', value: data.value?.sourceOnlyCount || 0 },
        { name: '资料不足', value: data.value?.insufficientCount || 0 },
        { name: '调用失败', value: data.value?.errorCount || 0 },
        { name: '已停止', value: data.value?.cancelledCount || 0 },
      ],
    },
  ],
}));
const usage = computed<EChartsOption>(() => ({
  color: ['#748def'],
  tooltip: { trigger: 'axis' },
  grid: { left: 110, right: 32, top: 20, bottom: 26 },
  xAxis: {
    type: 'value',
    minInterval: 1,
    axisLabel: { color: '#8490a5' },
    splitLine: { lineStyle: { color: '#f0f3f8' } },
  },
  yAxis: {
    type: 'category',
    data:
      data.value?.knowledgeUsage
        .slice(0, 7)
        .map((item) => item.name)
        .reverse() || [],
    axisLabel: { width: 95, overflow: 'truncate', color: '#657187' },
    axisTick: { show: false },
    axisLine: { show: false },
  },
  series: [
    {
      name: '使用次数',
      type: 'bar',
      barMaxWidth: 18,
      itemStyle: { borderRadius: [0, 5, 5, 0] },
      data:
        data.value?.knowledgeUsage
          .slice(0, 7)
          .map((item) => item.total)
          .reverse() || [],
    },
  ],
}));
const feedbackLabels: Record<string, string> = {
  PENDING: '待审核',
  ACCEPTED: '已受理',
  PROCESSING: '修正中',
  VERIFYING: '待验证',
  COMPLETED: '已完成',
  REJECTED: '已驳回',
};
const feedbackTotal = computed(
  () => data.value?.feedbackCounts.reduce((sum, item) => sum + item.total, 0) || 0,
);
</script>
<template>
  <div v-loading="loading" class="page overview-page">
    <div class="page-header">
      <div>
        <h1>数据总览</h1>
      </div>
      <div class="inline-items">
        <el-select v-model="days" class="range-select">
          <el-option :value="7" label="最近 7 天" />
          <el-option :value="30" label="最近 30 天" />
          <el-option :value="90" label="最近 90 天" />
        </el-select>
        <el-button @click="load">
          <RefreshCw :size="15" />
          刷新
        </el-button>
      </div>
    </div>
    <div class="metrics-grid">
      <RouterLink v-for="item in metrics" :key="item.label" :to="item.target" class="metric-card">
        <div class="metric-top">
          <span class="metric-icon" :class="item.color">
            <component :is="item.icon" :size="20" />
          </span>
          <ArrowUpRight :size="16" />
        </div>
        <span>{{ item.label }}</span>
        <strong>{{ item.value.toLocaleString() }}</strong>
      </RouterLink>
    </div>
    <div class="chart-grid">
      <section class="panel trend-panel">
        <div class="panel-heading">
          <h2>问答趋势</h2>
          <span class="muted">每日问答次数</span>
        </div>
        <ChartPanel :option="trend" />
      </section>
      <section class="panel">
        <div class="panel-heading">
          <h2>回答情况</h2>
          <span class="muted">{{ days }} 天</span>
        </div>
        <ChartPanel :option="answers" />
      </section>
      <section class="panel">
        <div class="panel-heading">
          <h2>知识库使用排行</h2>
          <span class="muted">近 {{ days }} 天 · 前 7 个</span>
        </div>
        <ChartPanel :option="usage" />
      </section>
      <section class="panel">
        <div class="panel-heading">
          <h2>纠错处理</h2>
          <span class="muted">{{ feedbackTotal }} 条反馈</span>
        </div>
        <div class="feedback-bars">
          <div
            v-for="state in [
              'PENDING',
              'ACCEPTED',
              'PROCESSING',
              'VERIFYING',
              'COMPLETED',
              'REJECTED',
            ]"
            :key="state"
          >
            <span>{{ feedbackLabels[state] }}</span>
            <el-progress
              :percentage="
                feedbackTotal
                  ? Math.round(
                      ((data?.feedbackCounts.find((item) => item.status === state)?.total || 0) /
                        feedbackTotal) *
                        100,
                    )
                  : 0
              "
              :show-text="false"
              :stroke-width="7"
              :color="state === 'COMPLETED' ? '#40b394' : '#8195ec'"
            />
            <strong>
              {{ data?.feedbackCounts.find((item) => item.status === state)?.total || 0 }}
            </strong>
          </div>
        </div>
      </section>
    </div>
    <section class="panel">
      <div class="panel-heading">
        <h2>知识库统计</h2>
      </div>
      <el-table :data="data?.knowledgeUsage ?? []" row-key="id" empty-text="暂无可统计的知识库">
        <el-table-column prop="name" label="知识库" min-width="150" />
        <el-table-column prop="documentCount" label="当前文档" min-width="110" sortable />
        <el-table-column prop="chunkCount" label="有效片段" min-width="110" sortable />
        <el-table-column prop="total" :label="`近 ${days} 天选用`" min-width="140" sortable />
        <el-table-column prop="citationCount" :label="`近 ${days} 天引用`" min-width="140" sortable />
      </el-table>
    </section>
    <div class="performance-strip">
      <Clock3 :size="20" />
      <span>响应耗时</span>
      <div>
        <strong>
          {{ ((data?.performance.averageMs || 0) / 1000).toFixed(2) }}
          <small>秒</small>
        </strong>
        <span>平均响应</span>
      </div>
      <div>
        <strong>
          {{ ((data?.performance.p95Ms || 0) / 1000).toFixed(2) }}
          <small>秒</small>
        </strong>
        <span>P95 响应</span>
      </div>
      <div>
        <strong>
          {{ data?.publishedCount || 0 }}
          <small>份</small>
        </strong>
        <span>已发布文档</span>
      </div>
    </div>
  </div>
</template>
