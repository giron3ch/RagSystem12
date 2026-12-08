<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import { MessageSquareWarning, RefreshCw, Search, ExternalLink } from 'lucide-vue-next';
import { api, patch } from '../api';
import { dateTime, report, statusLabels } from '../utils';
import type {
  Citation,
  DocumentVersion,
  Feedback,
  KnowledgeBase,
  KnowledgeDocument,
} from '../types';
const route = useRoute();
const router = useRouter();
const managing = computed(() => !!route.meta.admin);
const rows = ref<Feedback[]>([]);
const loading = ref(false);
const search = ref('');
const status = ref('');
const category = ref('');
const page = ref(1);
const open = ref(false);
const detail = ref<
  | (Feedback & {
      question?: string;
      answer?: { content: string; citations?: Citation[] };
      citations?: Citation[];
    })
  | null
>(null);
const detailLoading = ref(false);
const saving = ref(false);
const documents = ref<KnowledgeDocument[]>([]);
const versions = ref<DocumentVersion[]>([]);
const form = reactive({
  status: '',
  adminNote: '',
  documentId: null as number | null,
  targetVersionId: null as number | null,
});
const states = ['PENDING', 'ACCEPTED', 'PROCESSING', 'VERIFYING', 'COMPLETED', 'REJECTED'];
const stateText: Record<string, string> = {
  ...statusLabels,
  PENDING: '待审核',
  ACCEPTED: '已受理',
  PROCESSING: '修正中',
};
const transitions: Record<string, string[]> = {
  PENDING: ['ACCEPTED', 'REJECTED'],
  ACCEPTED: ['PROCESSING'],
  PROCESSING: ['VERIFYING'],
  VERIFYING: ['PROCESSING', 'COMPLETED'],
  COMPLETED: [],
  REJECTED: [],
};
const filtered = computed(() =>
  rows.value.filter(
    (item) =>
      (!status.value || item.status === status.value) &&
      (!category.value || item.category === category.value) &&
      `${item.description} ${item.displayName || item.userName || ''} ${item.id}`
        .toLowerCase()
        .includes(search.value.toLowerCase()),
  ),
);
const paged = computed(() => filtered.value.slice((page.value - 1) * 10, page.value * 10));
async function load() {
  loading.value = true;
  try {
    rows.value = await api<Feedback[]>('/feedback');
  } catch (error) {
    report(error);
  } finally {
    loading.value = false;
  }
}
async function getVersions(id: number | null) {
  versions.value = [];
  form.targetVersionId = null;
  if (!id) return;
  try {
    const document = await api<KnowledgeDocument>(`/documents/${id}`);
    versions.value = document.versions || [];
  } catch (error) {
    report(error);
  }
}
async function show(item: Feedback) {
  open.value = true;
  detailLoading.value = true;
  detail.value = null;
  try {
    const result = await api<Feedback>(`/feedback/${item.id}`);
    detail.value = result;
    Object.assign(form, {
      status: transitions[result.status]?.[0] || result.status,
      adminNote: result.adminNote || '',
      documentId: result.documentId || null,
    });
    if (managing.value) {
      await getVersions(form.documentId);
      form.targetVersionId = result.targetVersionId || null;
    }
  } catch (error) {
    report(error);
  } finally {
    detailLoading.value = false;
  }
}
async function save() {
  if (!detail.value) return;
  if (!form.adminNote.trim()) return void ElMessage.warning('请填写处理说明');
  saving.value = true;
  try {
    await patch(`/feedback/${detail.value.id}`, form);
    ElMessage.success('处理记录已保存');
    await show(detail.value);
    await load();
  } catch (error) {
    report(error);
  } finally {
    saving.value = false;
  }
}
onMounted(async () => {
  await load();
  if (managing.value) {
    try {
      const bases = await api<KnowledgeBase[]>('/knowledge-bases');
      const results = await Promise.all(
        bases.map((base) => api<KnowledgeDocument[]>(`/knowledge-bases/${base.id}/documents`)),
      );
      documents.value = results.flat();
    } catch (error) {
      report(error);
    }
  }
});
</script>
<template>
  <div class="page">
    <div class="page-header">
      <div>
        <h1>{{ managing ? '反馈与知识纠错' : '我的反馈' }}</h1>
      </div>
      <span class="muted">{{ rows.length }} 条反馈</span>
    </div>
    <section class="panel">
      <div class="filter-bar">
        <el-input
          v-model="search"
          placeholder="搜索反馈内容"
          clearable
          class="search-input"
          @input="page = 1"
        >
          <template #prefix><Search :size="16" /></template>
        </el-input>
        <el-select v-model="status" clearable placeholder="全部状态" @change="page = 1">
          <el-option v-for="item in states" :key="item" :value="item" :label="stateText[item]" />
        </el-select>
        <el-select v-model="category" clearable placeholder="全部类型" @change="page = 1">
          <el-option
            v-for="item in ['内容错误', '答非所问', '来源错误', '内容不完整']"
            :key="item"
            :value="item"
          />
        </el-select>
        <button class="icon-button filter-refresh" aria-label="刷新反馈" @click="load">
          <RefreshCw :size="17" />
        </button>
      </div>
      <el-table v-loading="loading" :data="paged">
        <el-table-column label="编号" width="80">
          <template #default="{ row }">
            <span class="muted">#{{ row.id }}</span>
          </template>
        </el-table-column>
        <el-table-column label="问题描述" min-width="260">
          <template #default="{ row }">
            <button class="table-link" @click="show(row)">{{ row.description }}</button>
          </template>
        </el-table-column>
        <el-table-column prop="category" label="类型" width="110" />
        <el-table-column label="状态" width="115">
          <template #default="{ row }">
            <span
              class="status-badge"
              :class="
                ['COMPLETED'].includes(row.status)
                  ? 'good'
                  : row.status === 'REJECTED'
                    ? 'bad'
                    : 'working'
              "
            >
              <i />
              {{ stateText[row.status] }}
            </span>
          </template>
        </el-table-column>
        <el-table-column label="提交时间" min-width="160">
          <template #default="{ row }">{{ dateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button link type="primary" @click="show(row)">
              {{ managing ? '处理' : '查看' }}
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <div class="table-empty">
            <MessageSquareWarning :size="30" />
            <span>暂无反馈</span>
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
    </section>
    <el-drawer v-model="open" title="反馈详情" size="min(680px, 94vw)">
      <div v-loading="detailLoading">
        <template v-if="detail">
          <div class="feedback-summary">
            <span class="tag-label">{{ detail.category }}</span>
            <span class="status-badge working">
              <i />
              {{ stateText[detail.status] }}
            </span>
            <small>{{ dateTime(detail.createdAt) }}</small>
          </div>
          <h3 class="detail-label">问题描述</h3>
          <p class="text-block">{{ detail.description }}</p>
          <template v-if="detail.question">
            <h3 class="detail-label">原始问题</h3>
            <p class="text-block">{{ detail.question }}</p>
          </template>
          <h3 class="detail-label">关联回答</h3>
          <p class="quoted-answer">
            {{ detail.answer?.content || detail.answerContent || detail.messageContent || '—' }}
          </p>
          <div
            v-if="(detail.answer?.citations || detail.citations)?.length"
            class="feedback-sources"
          >
            <div v-for="source in detail.answer?.citations || detail.citations" :key="source.id">
              <strong>{{ source.title }} · v{{ source.versionNo }}</strong>
              <p>{{ source.content }}</p>
            </div>
          </div>
          <template v-if="managing && transitions[detail.status]?.length">
            <h3 class="detail-label">处理反馈</h3>
            <el-form label-position="top">
              <el-form-item label="处理状态">
                <el-select v-model="form.status">
                  <el-option
                    v-for="item in transitions[detail.status]"
                    :key="item"
                    :value="item"
                    :label="stateText[item]"
                  />
                </el-select>
              </el-form-item>
              <el-form-item label="关联修订文档">
                <el-select
                  v-model="form.documentId"
                  clearable
                  filterable
                  placeholder="选择需修订的文档"
                  @change="getVersions"
                >
                  <el-option
                    v-for="item in documents"
                    :key="item.id"
                    :label="item.title"
                    :value="item.id"
                  />
                </el-select>
                <el-button
                  v-if="form.documentId"
                  link
                  type="primary"
                  @click="router.push('/admin/knowledge')"
                >
                  <ExternalLink :size="13" />
                  知识管理
                </el-button>
              </el-form-item>
              <el-form-item v-if="form.documentId" label="目标版本">
                <el-select v-model="form.targetVersionId" clearable placeholder="选择修订后的版本">
                  <el-option
                    v-for="item in versions"
                    :key="item.id"
                    :value="item.id"
                    :label="`v${item.versionNo} · ${statusLabels[item.status] || item.status}`"
                  />
                </el-select>
              </el-form-item>
              <el-form-item label="处理说明">
                <el-input
                  v-model="form.adminNote"
                  type="textarea"
                  :rows="4"
                  maxlength="2000"
                  show-word-limit
                />
              </el-form-item>
              <el-button type="primary" :loading="saving" @click="save">保存处理记录</el-button>
            </el-form>
          </template>
          <template v-else-if="detail.adminNote">
            <h3 class="detail-label">处理说明</h3>
            <p class="text-block">{{ detail.adminNote }}</p>
          </template>
          <h3 class="detail-label">处理记录</h3>
          <el-timeline>
            <el-timeline-item
              v-for="event in detail.events"
              :key="event.id"
              :timestamp="dateTime(event.createdAt)"
            >
              <strong>{{ stateText[event.action] || event.action }}</strong>
              <p>{{ event.note }}</p>
              <small class="muted">{{ event.displayName || event.actorName }}</small>
            </el-timeline-item>
          </el-timeline>
          <el-empty v-if="!detail.events?.length" description="暂无处理记录" :image-size="60" />
        </template>
      </div>
    </el-drawer>
  </div>
</template>
