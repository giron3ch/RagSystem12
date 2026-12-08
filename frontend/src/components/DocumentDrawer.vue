<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Download, FileText, RefreshCw, Send } from 'lucide-vue-next';
import { api, download, post, put, remove } from '../api';
import { dateTime, report, tagsOf } from '../utils';
import type { Category, DocumentVersion, KnowledgeDocument, Tag } from '../types';
import StatusBadge from './StatusBadge.vue';
const open = defineModel<boolean>({ required: true });
const props = defineProps<{
  documentId: number | null;
  editable: boolean;
  categories: Category[];
  tags: Tag[];
}>();
const emit = defineEmits<{ changed: [] }>();
const document = ref<KnowledgeDocument | null>(null);
const version = ref<DocumentVersion | null>(null);
const comparison = ref<DocumentVersion | null>(null);
const selectedVersion = ref<number | null>(null);
const comparisonId = ref<number | null>(null);
const tab = ref('content');
const loading = ref(false);
const saving = ref(false);
const revisionOpen = ref(false);
const revision = reactive({ content: '', changeNote: '' });
const revisionMode = ref('text');
const editingVersionId = ref<number | null>(null);
const revisionFile = ref<File | null>(null);
const metadata = reactive({
  title: '',
  description: '',
  categoryId: null as number | null,
  tags: [] as string[],
});
const versions = computed(() => document.value?.versions || []);
let request = 0;
async function load(preferred?: number) {
  if (!props.documentId) return;
  const current = ++request;
  loading.value = true;
  try {
    const detail = await api<KnowledgeDocument>(`/documents/${props.documentId}`);
    if (current !== request) return;
    document.value = detail;
    Object.assign(metadata, {
      title: detail.title,
      description: detail.description || '',
      categoryId: detail.categoryId,
      tags: tagsOf(detail.tags),
    });
    selectedVersion.value = preferred || detail.versions?.[0]?.id || detail.currentVersionId;
    if (selectedVersion.value)
      version.value = await api<DocumentVersion>(`/versions/${selectedVersion.value}`);
    else version.value = null;
  } catch (error) {
    report(error);
  } finally {
    if (current === request) loading.value = false;
  }
}
watch(open, (value) => {
  if (value) {
    tab.value = 'content';
    comparison.value = null;
    comparisonId.value = null;
    void load();
  } else {
    request++;
    document.value = null;
    version.value = null;
  }
});
async function selectVersion(id: number) {
  loading.value = true;
  try {
    version.value = await api<DocumentVersion>(`/versions/${id}`);
  } catch (error) {
    report(error);
  } finally {
    loading.value = false;
  }
}
async function compare(id: number) {
  try {
    comparison.value = id ? await api<DocumentVersion>(`/versions/${id}`) : null;
  } catch (error) {
    report(error);
  }
}
async function saveMetadata() {
  if (!document.value) return;
  saving.value = true;
  try {
    await put(`/documents/${document.value.id}`, metadata);
    await load(selectedVersion.value || undefined);
    emit('changed');
    ElMessage.success('文档信息已保存');
  } catch (error) {
    report(error);
  } finally {
    saving.value = false;
  }
}
function startRevision(editExisting = false) {
  editingVersionId.value = editExisting ? version.value?.id || null : null;
  revision.content = version.value?.content || '';
  revision.changeNote = '';
  revisionMode.value = 'text';
  revisionFile.value = null;
  revisionOpen.value = true;
}
function chooseRevision(event: Event) {
  revisionFile.value = (event.target as HTMLInputElement).files?.[0] || null;
}
function startFileRevision() {
  startRevision(false);
  revisionMode.value = 'file';
}
async function downloadOriginal() {
  if (!version.value) return;
  try {
    await download(
      `/versions/${version.value.id}/file`,
      version.value.filename || version.value.fileName || document.value?.filename || 'document',
    );
  } catch (error) {
    report(error);
  }
}
async function saveRevision() {
  if (!document.value) return;
  if (
    !revision.changeNote.trim() ||
    (revisionMode.value === 'text' ? !revision.content.trim() : !revisionFile.value)
  )
    return void ElMessage.warning('请填写修改说明及正文，或选择修订文件');
  saving.value = true;
  try {
    if (revisionMode.value === 'file' && revisionFile.value) {
      if (revisionFile.value.size > 50 * 1024 * 1024) throw new Error('文件不能超过 50 MB');
      const payload = new FormData();
      payload.append('file', revisionFile.value);
      payload.append('changeNote', revision.changeNote);
      await api(`/documents/${document.value.id}/versions/upload`, {
        method: 'POST',
        body: payload,
      });
    } else if (editingVersionId.value) await put(`/versions/${editingVersionId.value}`, revision);
    else await post(`/documents/${document.value.id}/versions`, revision);
    revisionOpen.value = false;
    await load();
    emit('changed');
    ElMessage.success('修订已提交处理');
  } catch (error) {
    report(error);
  } finally {
    saving.value = false;
  }
}
async function discardVersion() {
  if (!version.value) return;
  try {
    await ElMessageBox.confirm(`放弃未发布版本 v${version.value.versionNo}？`, '放弃修订', {
      confirmButtonText: '放弃',
      cancelButtonText: '取消',
      type: 'warning',
    });
    await remove(`/versions/${version.value.id}`);
    await load();
    emit('changed');
    ElMessage.success('已放弃修订');
  } catch (error) {
    report(error);
  }
}
async function perform(action: 'publish' | 'index' | 'restore') {
  if (!version.value || !document.value) return;
  saving.value = true;
  try {
    if (action !== 'index')
      await ElMessageBox.confirm(
        action === 'publish'
          ? `将 v${version.value.versionNo} 设为当前发布版本？`
          : `恢复 v${version.value.versionNo} 为当前有效版本？`,
        action === 'publish' ? '发布版本' : '恢复版本',
        { confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning' },
      );
    await post(
      action === 'restore'
        ? `/documents/${document.value.id}/restore/${version.value.id}`
        : `/versions/${version.value.id}/${action}`,
    );
    await load(selectedVersion.value || undefined);
    emit('changed');
    ElMessage.success(action === 'index' ? '索引任务已提交' : '版本已生效');
  } catch (error) {
    report(error);
  } finally {
    saving.value = false;
  }
}
</script>
<template>
  <el-drawer
    v-model="open"
    :title="document?.title || '文档详情'"
    size="min(900px, 94vw)"
    destroy-on-close
  >
    <div v-loading="loading" class="document-detail">
      <template v-if="document">
        <div class="document-toolbar">
          <div class="inline-items">
            <FileText :size="20" />
            <el-select v-model="selectedVersion" class="version-select" @change="selectVersion">
              <el-option
                v-for="item in versions"
                :key="item.id"
                :value="item.id"
                :label="`v${item.versionNo} · ${item.id === document.currentVersionId ? '当前发布' : dateTime(item.createdAt)}`"
              />
            </el-select>
            <StatusBadge v-if="version" :status="version.status" />
          </div>
          <button
            class="icon-button"
            aria-label="刷新文档"
            @click="load(selectedVersion || undefined)"
          >
            <RefreshCw :size="16" />
          </button>
        </div>
        <el-button v-if="version?.fileAvailable" link type="primary" @click="downloadOriginal">
          <Download :size="14" />
          查看原始文件
        </el-button>
        <p v-if="version?.changeNote" class="version-note">{{ version.changeNote }}</p>
        <div v-if="editable && !version" class="detail-actions">
          <el-button type="primary" @click="startRevision(false)">新建修订</el-button>
        </div>
        <div v-if="editable && version" class="detail-actions">
          <el-button v-if="version.status === 'FAILED'" @click="startFileRevision">
            上传新文件
          </el-button>
          <el-button
            v-if="['PUBLISHED', 'ARCHIVED'].includes(version.status)"
            @click="startRevision(false)"
          >
            新建修订
          </el-button>
          <el-button
            v-if="['DRAFT', 'FAILED', 'READY'].includes(version.status)"
            @click="startRevision(true)"
          >
            编辑修订
          </el-button>
          <el-button
            v-if="version.status === 'READY'"
            type="primary"
            :loading="saving"
            @click="perform('publish')"
          >
            <Send :size="15" />
            发布版本
          </el-button>
          <el-button
            v-if="['FAILED', 'DRAFT', 'READY'].includes(version.status)"
            :loading="saving"
            @click="perform('index')"
          >
            重建索引
          </el-button>
          <el-button
            v-if="
              version.status === 'ARCHIVED' ||
              (document.status === 'DISABLED' && ['READY', 'PUBLISHED'].includes(version.status))
            "
            :loading="saving"
            @click="perform('restore')"
          >
            恢复此版本
          </el-button>
          <el-button
            v-if="['DRAFT', 'FAILED', 'READY'].includes(version.status)"
            link
            type="danger"
            @click="discardVersion"
          >
            放弃修订
          </el-button>
        </div>
        <el-tabs v-model="tab">
          <el-tab-pane label="正文预览" name="content">
            <div class="document-content">
              {{ version?.content || '暂无解析内容' }}
            </div>
          </el-tab-pane>
          <el-tab-pane :label="`知识片段 ${version?.chunks?.length || 0}`" name="chunks">
            <article v-for="chunk in version?.chunks" :key="chunk.id" class="chunk-card">
              <div>
                <strong>{{ chunk.positionLabel || `片段 ${chunk.ordinalNo}` }}</strong>
                <span>{{ chunk.content.length }} 字</span>
              </div>
              <p v-if="chunk.heading" class="chunk-heading">{{ chunk.heading }}</p>
              <p>{{ chunk.content }}</p>
            </article>
            <el-empty v-if="!version?.chunks?.length" description="暂无知识片段" :image-size="72" />
          </el-tab-pane>
          <el-tab-pane v-if="editable" label="文档信息" name="metadata">
            <el-form label-position="top">
              <el-form-item label="文档标题">
                <el-input v-model="metadata.title" maxlength="200" />
              </el-form-item>
              <el-form-item label="简介">
                <el-input
                  v-model="metadata.description"
                  type="textarea"
                  :rows="3"
                  maxlength="1000"
                />
              </el-form-item>
              <el-form-item label="分类">
                <el-select
                  v-model="metadata.categoryId"
                  clearable
                  placeholder="未分类"
                  @clear="metadata.categoryId = null"
                >
                  <el-option
                    v-for="item in categories"
                    :key="item.id"
                    :label="item.name"
                    :value="item.id"
                  />
                </el-select>
              </el-form-item>
              <el-form-item label="标签">
                <el-select v-model="metadata.tags" multiple filterable clearable>
                  <el-option
                    v-for="item in tags"
                    :key="item.id"
                    :label="item.name"
                    :value="item.name"
                  />
                </el-select>
              </el-form-item>
              <el-button type="primary" :loading="saving" @click="saveMetadata">保存信息</el-button>
            </el-form>
          </el-tab-pane>
          <el-tab-pane v-if="editable && versions.length > 1" label="版本对照" name="compare">
            <el-select v-model="comparisonId" placeholder="选择对照版本" @change="compare">
              <el-option
                v-for="item in versions.filter((item) => item.id !== selectedVersion)"
                :key="item.id"
                :label="`v${item.versionNo}`"
                :value="item.id"
              />
            </el-select>
            <div class="version-comparison">
              <div>
                <h4>当前查看 v{{ version?.versionNo }}</h4>
                <pre>{{ version?.content }}</pre>
              </div>
              <div>
                <h4>{{ comparison ? `对照 v${comparison.versionNo}` : '选择版本' }}</h4>
                <pre>{{ comparison?.content }}</pre>
              </div>
            </div>
          </el-tab-pane>
        </el-tabs>
      </template>
    </div>
  </el-drawer>
  <el-dialog
    v-model="revisionOpen"
    title="修订正文"
    width="min(800px, 92vw)"
    append-to-body
    :close-on-click-modal="false"
  >
    <el-form label-position="top">
      <el-form-item v-if="!editingVersionId" label="修订方式">
        <el-radio-group v-model="revisionMode">
          <el-radio-button value="text">编辑正文</el-radio-button>
          <el-radio-button value="file">上传新文件</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="revisionMode === 'file'" label="修订文件">
        <input type="file" accept=".pdf,.docx,.txt" @change="chooseRevision" />
      </el-form-item>
      <el-form-item v-else label="正文">
        <el-input v-model="revision.content" type="textarea" :rows="17" />
      </el-form-item>
      <el-form-item label="修改说明">
        <el-input v-model="revision.changeNote" placeholder="填写本次修订内容" maxlength="500" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="revisionOpen = false">取消</el-button>
      <el-button type="primary" :loading="saving" @click="saveRevision">保存并构建索引</el-button>
    </template>
  </el-dialog>
</template>
