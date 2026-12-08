<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import {
  BookOpen,
  FileText,
  FolderOpen,
  Plus,
  RefreshCw,
  Search,
  Settings2,
  UploadCloud,
  MoreHorizontal,
} from 'lucide-vue-next';
import { ElMessage, ElMessageBox } from 'element-plus';
import { api, post, put, remove } from '../api';
import { dateTime, report, tagsOf } from '../utils';
import type { Category, KnowledgeBase, KnowledgeDocument, Tag } from '../types';
import StatusBadge from '../components/StatusBadge.vue';
import DocumentDrawer from '../components/DocumentDrawer.vue';
import TaxonomyDialog from '../components/TaxonomyDialog.vue';

const route = useRoute();
const editable = computed(() => !!route.meta.admin);
const bases = ref<KnowledgeBase[]>([]);
const selectedBaseId = ref<number | null>(null);
const currentBase = computed(() => bases.value.find((item) => item.id === selectedBaseId.value));
const documents = ref<KnowledgeDocument[]>([]);
const categories = ref<Category[]>([]);
const tags = ref<Tag[]>([]);
const search = ref('');
const categoryId = ref<number | null>(null);
const tag = ref('');
const loading = ref(false);
const page = ref(1);
const selectedRows = ref<KnowledgeDocument[]>([]);
const displayed = computed(() => documents.value.slice((page.value - 1) * 10, page.value * 10));
const detailOpen = ref(false);
const detailId = ref<number | null>(null);
const taxonomyOpen = ref(false);
const baseOpen = ref(false);
const editingBaseId = ref<number | null>(null);
const baseForm = reactive({ name: '', description: '', enabled: true });
const saving = ref(false);
const uploadOpen = ref(false);
const uploadTab = ref('file');
const uploadForm = reactive({
  title: '',
  content: '',
  categoryId: null as number | null,
  tags: [] as string[],
});
const files = ref<File[]>([]);
const fileInput = ref<HTMLInputElement>();
const uploading = ref(false);
const uploadProgress = ref(0);
const uploadResults = ref<{ name: string; success: boolean; message: string }[]>([]);
const batchOpen = ref(false);
const batchCategory = ref<number | null>(null);
const batchTags = ref<string[]>([]);
let timer: ReturnType<typeof setInterval> | undefined;
let debounce: ReturnType<typeof setTimeout> | undefined;
let sequence = 0;
async function loadBases() {
  bases.value = await api<KnowledgeBase[]>('/knowledge-bases');
  if (!bases.value.some((item) => item.id === selectedBaseId.value))
    selectedBaseId.value = bases.value[0]?.id || null;
}
async function loadTaxonomy() {
  if (!selectedBaseId.value) return;
  const id = selectedBaseId.value;
  const result = await Promise.all([
    api<Category[]>(`/knowledge-bases/${id}/categories`),
    api<Tag[]>(`/knowledge-bases/${id}/tags`),
  ]);
  if (id === selectedBaseId.value) [categories.value, tags.value] = result;
}
async function loadDocuments(silent = false) {
  if (!selectedBaseId.value) {
    documents.value = [];
    return;
  }
  const request = ++sequence;
  if (!silent) loading.value = true;
  try {
    const query = new URLSearchParams({ query: search.value, tag: tag.value || '' });
    if (categoryId.value) query.set('categoryId', String(categoryId.value));
    const result = await api<KnowledgeDocument[]>(
      `/knowledge-bases/${selectedBaseId.value}/documents?${query}`,
    );
    if (request === sequence) {
      documents.value = result;
      if ((page.value - 1) * 10 >= result.length) page.value = 1;
    }
  } catch (error) {
    if (!silent) report(error);
  } finally {
    if (request === sequence) loading.value = false;
  }
}
watch(selectedBaseId, async () => {
  search.value = '';
  categoryId.value = null;
  tag.value = '';
  page.value = 1;
  selectedRows.value = [];
  try {
    await Promise.all([loadDocuments(), loadTaxonomy()]);
  } catch (error) {
    report(error);
  }
});
watch([search, categoryId, tag], () => {
  if (debounce) clearTimeout(debounce);
  debounce = setTimeout(() => {
    page.value = 1;
    void loadDocuments();
  }, 250);
});
function editBase(base?: KnowledgeBase) {
  editingBaseId.value = base?.id || null;
  Object.assign(baseForm, {
    name: base?.name || '',
    description: base?.description || '',
    enabled: base?.enabled ?? true,
  });
  baseOpen.value = true;
}
async function saveBase() {
  if (!baseForm.name.trim()) return void ElMessage.warning('请输入知识库名称');
  saving.value = true;
  try {
    if (editingBaseId.value) await put(`/knowledge-bases/${editingBaseId.value}`, baseForm);
    else {
      const base = await post<KnowledgeBase>('/knowledge-bases', baseForm);
      selectedBaseId.value = base.id;
    }
    await loadBases();
    baseOpen.value = false;
    ElMessage.success('知识库已保存');
  } catch (error) {
    report(error);
  } finally {
    saving.value = false;
  }
}
async function baseAction(command: string) {
  if (!currentBase.value) return;
  if (command === 'edit') return editBase(currentBase.value);
  try {
    await ElMessageBox.confirm(`删除知识库“${currentBase.value.name}”及其文档？`, '删除知识库', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    });
    await remove(`/knowledge-bases/${currentBase.value.id}`);
    await loadBases();
    ElMessage.success('知识库已删除');
  } catch (error) {
    report(error);
  }
}
function beginUpload() {
  Object.assign(uploadForm, { title: '', content: '', categoryId: null, tags: [] });
  files.value = [];
  uploadResults.value = [];
  uploadProgress.value = 0;
  uploadTab.value = 'file';
  uploadOpen.value = true;
}
function selectFiles(event: Event) {
  files.value = Array.from((event.target as HTMLInputElement).files || []);
  uploadResults.value = [];
}
async function upload() {
  if (!selectedBaseId.value) return;
  if (uploadTab.value === 'text' && (!uploadForm.title.trim() || !uploadForm.content.trim()))
    return void ElMessage.warning('请填写标题和正文');
  if (uploadTab.value === 'file' && !files.value.length)
    return void ElMessage.warning('请选择文件');
  uploading.value = true;
  uploadResults.value = [];
  uploadProgress.value = 0;
  try {
    if (uploadTab.value === 'text') {
      await post(`/knowledge-bases/${selectedBaseId.value}/documents/text`, uploadForm);
      uploadOpen.value = false;
      ElMessage.success('文档已提交处理');
    } else {
      for (const [index, file] of files.value.entries()) {
        try {
          if (!/\.(pdf|docx|txt)$/i.test(file.name)) throw new Error('支持 PDF、DOCX、TXT');
          if (file.size > 50 * 1024 * 1024) throw new Error('文件不能超过 50 MB');
          const data = new FormData();
          data.append('file', file);
          data.append(
            'title',
            files.value.length === 1 && uploadForm.title.trim()
              ? uploadForm.title.trim()
              : file.name.replace(/\.[^.]+$/, ''),
          );
          data.append('tags', JSON.stringify(uploadForm.tags));
          if (uploadForm.categoryId) data.append('categoryId', String(uploadForm.categoryId));
          await api(`/knowledge-bases/${selectedBaseId.value}/documents`, {
            method: 'POST',
            body: data,
          });
          uploadResults.value.push({ name: file.name, success: true, message: '已提交处理' });
        } catch (error) {
          uploadResults.value.push({
            name: file.name,
            success: false,
            message: error instanceof Error ? error.message : '上传失败',
          });
        }
        uploadProgress.value = Math.round(((index + 1) / files.value.length) * 100);
      }
      if (uploadResults.value.every((item) => item.success)) ElMessage.success('文档已提交处理');
    }
    await Promise.all([loadDocuments(), loadBases()]);
  } catch (error) {
    report(error);
  } finally {
    uploading.value = false;
  }
}
function showDetail(row: KnowledgeDocument) {
  detailId.value = row.id;
  detailOpen.value = true;
}
async function documentAction(command: string, row: KnowledgeDocument) {
  try {
    if (command === 'view') return showDetail(row);
    if (command === 'publish' && row.latestVersionId) {
      await ElMessageBox.confirm(`发布“${row.title}”的最新版本？`, '发布文档', {
        confirmButtonText: '发布',
        cancelButtonText: '取消',
      });
      await post(`/versions/${row.latestVersionId}/publish`);
    } else if (command === 'index' && row.latestVersionId)
      await post(`/versions/${row.latestVersionId}/index`);
    else if (command === 'disable') {
      await ElMessageBox.confirm('停用后，该文档将不再用于问答。', '停用文档', {
        confirmButtonText: '停用',
        cancelButtonText: '取消',
        type: 'warning',
      });
      await post(`/documents/${row.id}/disable`);
    } else if (command === 'delete') {
      await ElMessageBox.confirm(`删除文档“${row.title}”？`, '删除文档', {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning',
      });
      await remove(`/documents/${row.id}`);
    }
    await loadDocuments();
    ElMessage.success('操作已完成');
  } catch (error) {
    report(error);
  }
}
async function saveBatch() {
  saving.value = true;
  try {
    await put(`/knowledge-bases/${selectedBaseId.value}/documents/metadata`, {
      documentIds: selectedRows.value.map((row) => row.id),
      categoryId: batchCategory.value,
      tags: batchTags.value,
    });
    batchOpen.value = false;
    await loadDocuments();
    ElMessage.success('分类与标签已更新');
  } catch (error) {
    report(error);
    await loadDocuments();
  } finally {
    saving.value = false;
  }
}
onMounted(async () => {
  try {
    await loadBases();
  } catch (error) {
    report(error);
  }
  timer = setInterval(() => {
    if (
      documents.value.some(
        (item) => item.latestVersionStatus === 'PROCESSING' || item.latestVersionStatus === 'DRAFT',
      )
    )
      void loadDocuments(true);
  }, 4000);
});
onBeforeUnmount(() => {
  sequence++;
  clearInterval(timer);
  clearTimeout(debounce);
});
</script>

<template>
  <div class="page knowledge-page">
    <div class="page-header">
      <div>
        <h1>{{ editable ? '知识管理' : '知识库' }}</h1>
      </div>
      <el-button v-if="editable" type="primary" @click="editBase()">
        <Plus :size="17" />
        创建知识库
      </el-button>
    </div>
    <div class="knowledge-grid">
      <button
        v-for="base in bases"
        :key="base.id"
        class="knowledge-card"
        :class="{ selected: base.id === selectedBaseId }"
        @click="selectedBaseId = base.id"
      >
        <div class="knowledge-card-top">
          <span class="folder-icon"><FolderOpen :size="22" /></span>
          <span class="tiny-pill" :class="{ disabled: !base.enabled }">
            {{ base.enabled ? '开放' : '未开放' }}
          </span>
        </div>
        <strong>{{ base.name }}</strong>
        <p>{{ base.description || '—' }}</p>
        <span class="knowledge-count">{{ base.documentCount ?? '—' }} 份文档</span>
      </button>
    </div>
    <el-empty v-if="!bases.length" description="暂无知识库" />
    <section v-if="currentBase" class="panel">
      <div class="panel-heading">
        <div>
          <h2>{{ currentBase.name }}</h2>
          <span class="muted">{{ documents.length }} 份文档</span>
        </div>
        <div class="inline-items">
          <el-button v-if="editable" @click="taxonomyOpen = true">
            <Settings2 :size="15" />
            分类与标签
          </el-button>
          <el-button v-if="editable" type="primary" @click="beginUpload">
            <UploadCloud :size="16" />
            上传文档
          </el-button>
          <el-dropdown v-if="editable" @command="baseAction">
            <button class="icon-button" aria-label="知识库设置">
              <MoreHorizontal :size="19" />
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="edit">编辑知识库</el-dropdown-item>
                <el-dropdown-item command="delete">删除知识库</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>
      <div class="filter-bar">
        <el-input v-model="search" clearable placeholder="搜索文档" class="search-input">
          <template #prefix><Search :size="16" /></template>
        </el-input>
        <el-select v-model="categoryId" clearable placeholder="全部分类" @clear="categoryId = null">
          <el-option
            v-for="item in categories"
            :key="item.id"
            :value="item.id"
            :label="item.name"
          />
        </el-select>
        <el-select v-model="tag" clearable placeholder="全部标签">
          <el-option v-for="item in tags" :key="item.id" :value="item.name" :label="item.name" />
        </el-select>
        <el-button
          v-if="editable && selectedRows.length"
          @click="
            batchCategory = null;
            batchTags = [];
            batchOpen = true;
          "
        >
          批量归类 ({{ selectedRows.length }})
        </el-button>
        <button class="icon-button filter-refresh" aria-label="刷新文档" @click="loadDocuments()">
          <RefreshCw :size="17" />
        </button>
      </div>
      <el-table
        v-loading="loading"
        :data="displayed"
        @selection-change="(rows: KnowledgeDocument[]) => (selectedRows = rows)"
      >
        <el-table-column v-if="editable" type="selection" width="45" />
        <el-table-column label="文档名称" min-width="250">
          <template #default="{ row }">
            <button class="table-document" @click="showDetail(row)">
              <span class="file-icon"><FileText :size="18" /></span>
              <span>
                <strong>{{ row.title }}</strong>
                <small>{{ row.filename || '文本知识' }}</small>
              </span>
            </button>
          </template>
        </el-table-column>
        <el-table-column label="分类" min-width="110">
          <template #default="{ row }">
            {{ categories.find((item) => item.id === row.categoryId)?.name || '未分类' }}
          </template>
        </el-table-column>
        <el-table-column label="标签" min-width="120">
          <template #default="{ row }">
            <span v-for="name in tagsOf(row.tags)" :key="name" class="tag-label">{{ name }}</span>
            <span v-if="!tagsOf(row.tags).length" class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="115">
          <template #default="{ row }">
            <StatusBadge
              :status="
                row.status === 'DISABLED'
                  ? 'DISABLED'
                  : row.latestVersionStatus || (row.currentVersionId ? 'PUBLISHED' : 'DRAFT')
              "
            />
          </template>
        </el-table-column>
        <el-table-column label="创建时间" min-width="150">
          <template #default="{ row }">
            <span class="table-date">{{ dateTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" @click="showDetail(row)">查看</el-button>
            <el-dropdown
              v-if="editable"
              @command="(command: string) => documentAction(command, row)"
            >
              <button class="icon-button" aria-label="文档操作">
                <MoreHorizontal :size="17" />
              </button>
              <template #dropdown>
                <el-dropdown-menu>
                  <el-dropdown-item v-if="row.latestVersionStatus === 'READY'" command="publish">
                    发布最新版本
                  </el-dropdown-item>
                  <el-dropdown-item v-if="row.latestVersionStatus === 'FAILED'" command="index">
                    重试索引
                  </el-dropdown-item>
                  <el-dropdown-item
                    v-if="row.currentVersionId && row.status !== 'DISABLED'"
                    command="disable"
                  >
                    停用文档
                  </el-dropdown-item>
                  <el-dropdown-item command="delete">删除文档</el-dropdown-item>
                </el-dropdown-menu>
              </template>
            </el-dropdown>
          </template>
        </el-table-column>
        <template #empty>
          <div class="table-empty">
            <BookOpen :size="30" />
            <span>暂无文档</span>
          </div>
        </template>
      </el-table>
      <div class="pagination">
        <el-pagination
          v-model:current-page="page"
          :page-size="10"
          :total="documents.length"
          layout="total, prev, pager, next"
        />
      </div>
    </section>
    <el-dialog
      v-model="baseOpen"
      :title="editingBaseId ? '编辑知识库' : '创建知识库'"
      width="500px"
    >
      <el-form label-position="top">
        <el-form-item label="名称">
          <el-input v-model="baseForm.name" maxlength="100" />
        </el-form-item>
        <el-form-item label="简介">
          <el-input v-model="baseForm.description" type="textarea" :rows="3" maxlength="1000" />
        </el-form-item>
        <el-form-item label="向用户开放"><el-switch v-model="baseForm.enabled" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="baseOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveBase">保存</el-button>
      </template>
    </el-dialog>
    <el-dialog
      v-model="uploadOpen"
      title="添加知识文档"
      width="610px"
      :close-on-click-modal="!uploading"
      :close-on-press-escape="!uploading"
      :show-close="!uploading"
    >
      <el-tabs v-model="uploadTab">
        <el-tab-pane label="上传文件" name="file" :disabled="uploading" />
        <el-tab-pane label="文本录入" name="text" :disabled="uploading" />
      </el-tabs>
      <el-form label-position="top" :disabled="uploading">
        <template v-if="uploadTab === 'file'">
          <input
            ref="fileInput"
            type="file"
            accept=".pdf,.docx,.txt"
            multiple
            hidden
            @change="selectFiles"
          />
          <button
            class="upload-zone"
            type="button"
            :disabled="uploading"
            @click="fileInput?.click()"
          >
            <UploadCloud :size="31" />
            <strong>{{ files.length ? `已选择 ${files.length} 个文件` : '选择文件' }}</strong>
            <span>PDF、DOCX、TXT · 单文件不超过 50 MB</span>
          </button>
          <div class="selected-files">
            <span v-for="file in files" :key="file.name">{{ file.name }}</span>
          </div>
        </template>
        <el-form-item v-if="uploadTab === 'text' || files.length <= 1" label="文档标题">
          <el-input v-model="uploadForm.title" placeholder="文件上传时可留空" maxlength="200" />
        </el-form-item>
        <el-form-item v-if="uploadTab === 'text'" label="正文">
          <el-input v-model="uploadForm.content" type="textarea" :rows="10" />
        </el-form-item>
        <div class="form-columns">
          <el-form-item label="分类">
            <el-select
              v-model="uploadForm.categoryId"
              clearable
              placeholder="未分类"
              @clear="uploadForm.categoryId = null"
            >
              <el-option
                v-for="item in categories"
                :key="item.id"
                :value="item.id"
                :label="item.name"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="标签">
            <el-select v-model="uploadForm.tags" multiple filterable clearable>
              <el-option
                v-for="item in tags"
                :key="item.id"
                :value="item.name"
                :label="item.name"
              />
            </el-select>
          </el-form-item>
        </div>
      </el-form>
      <el-progress v-if="uploading || uploadProgress" :percentage="uploadProgress" />
      <div class="upload-results">
        <div v-for="item in uploadResults" :key="item.name">
          <span>{{ item.name }}</span>
          <span :class="item.success ? 'success-text' : 'danger-text'">{{ item.message }}</span>
        </div>
      </div>
      <template #footer>
        <el-button :disabled="uploading" @click="uploadOpen = false">关闭</el-button>
        <el-button type="primary" :loading="uploading" @click="upload">
          {{ uploadTab === 'file' ? '上传并处理' : '保存并处理' }}
        </el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="batchOpen" title="批量调整分类与标签" width="480px">
      <el-form label-position="top">
        <el-form-item label="分类">
          <el-select v-model="batchCategory" clearable @clear="batchCategory = null">
            <el-option
              v-for="item in categories"
              :key="item.id"
              :value="item.id"
              :label="item.name"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="标签">
          <el-select v-model="batchTags" multiple>
            <el-option v-for="item in tags" :key="item.id" :value="item.name" :label="item.name" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="batchOpen = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveBatch">
          应用至 {{ selectedRows.length }} 份文档
        </el-button>
      </template>
    </el-dialog>
    <TaxonomyDialog
      v-if="selectedBaseId"
      v-model="taxonomyOpen"
      :base-id="selectedBaseId"
      @changed="loadTaxonomy"
    />
    <DocumentDrawer
      v-model="detailOpen"
      :document-id="detailId"
      :editable="editable"
      :categories="categories"
      :tags="tags"
      @changed="loadDocuments()"
    />
  </div>
</template>
