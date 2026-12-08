<script setup lang="ts">
import { ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Pencil, Plus, Trash2 } from 'lucide-vue-next';
import { api, post, put, remove } from '../api';
import { report } from '../utils';
import type { Category, Tag } from '../types';
const open = defineModel<boolean>({ required: true });
const props = defineProps<{ baseId: number }>();
const emit = defineEmits<{ changed: [] }>();
const categories = ref<Category[]>([]);
const tags = ref<Tag[]>([]);
const tab = ref('categories');
const name = ref('');
const parentId = ref<number | null>(null);
const editingId = ref<number | null>(null);
const busy = ref(false);
const deletingId = ref<number | null>(null);
const deleteOpen = ref(false);
const replacementId = ref<number | null>(null);
async function load() {
  [categories.value, tags.value] = await Promise.all([
    api<Category[]>(`/knowledge-bases/${props.baseId}/categories`),
    api<Tag[]>(`/knowledge-bases/${props.baseId}/tags`),
  ]);
}
function reset() {
  name.value = '';
  parentId.value = null;
  editingId.value = null;
}
watch(open, async (value) => {
  if (value) {
    reset();
    try {
      await load();
    } catch (error) {
      report(error);
    }
  }
});
watch(tab, reset);
async function save() {
  if (!name.value.trim()) return void ElMessage.warning('请输入名称');
  busy.value = true;
  try {
    const payload = {
      name: name.value.trim(),
      ...(tab.value === 'categories' ? { parentId: parentId.value } : {}),
    };
    if (editingId.value) await put(`/${tab.value}/${editingId.value}`, payload);
    else await post(`/knowledge-bases/${props.baseId}/${tab.value}`, payload);
    reset();
    await load();
    emit('changed');
    ElMessage.success('已保存');
  } catch (error) {
    report(error);
  } finally {
    busy.value = false;
  }
}
async function erase(id: number) {
  if (tab.value === 'categories') {
    deletingId.value = id;
    replacementId.value = null;
    deleteOpen.value = true;
    return;
  }
  try {
    await ElMessageBox.confirm('确认删除该条目？', '删除确认', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning',
    });
    await remove(`/${tab.value}/${id}`);
    await load();
    emit('changed');
    ElMessage.success('已删除');
  } catch (error) {
    report(error);
  }
}
async function deleteCategory() {
  if (!deletingId.value) return;
  busy.value = true;
  try {
    await remove(
      `/categories/${deletingId.value}${replacementId.value ? `?replacementId=${replacementId.value}` : ''}`,
    );
    deleteOpen.value = false;
    await load();
    emit('changed');
    ElMessage.success('分类已删除');
  } catch (error) {
    report(error);
  } finally {
    busy.value = false;
  }
}
function edit(item: Category | Tag) {
  editingId.value = item.id;
  name.value = item.name;
  parentId.value = 'parentId' in item ? item.parentId : null;
}
</script>
<template>
  <el-dialog v-model="open" title="分类与标签" width="620px">
    <el-tabs v-model="tab">
      <el-tab-pane label="知识分类" name="categories" />
      <el-tab-pane label="标签" name="tags" />
    </el-tabs>
    <div class="taxonomy-form">
      <el-input
        v-model="name"
        placeholder="名称"
        :maxlength="tab === 'tags' ? 40 : 100"
        @keyup.enter="save"
      />
      <el-select
        v-if="tab === 'categories'"
        v-model="parentId"
        clearable
        placeholder="根分类"
        @clear="parentId = null"
      >
        <el-option
          v-for="item in categories.filter((item) => item.id !== editingId)"
          :key="item.id"
          :label="item.name"
          :value="item.id"
        />
      </el-select>
      <el-button type="primary" :loading="busy" @click="save">
        <Plus v-if="!editingId" :size="15" />
        {{ editingId ? '保存' : '新增' }}
      </el-button>
      <el-button v-if="editingId" @click="reset">取消</el-button>
    </div>
    <el-table :data="tab === 'categories' ? categories : tags" max-height="360">
      <el-table-column prop="name" label="名称" />
      <el-table-column v-if="tab === 'categories'" label="上级分类">
        <template #default="{ row }">
          {{ categories.find((item) => item.id === row.parentId)?.name || '—' }}
        </template>
      </el-table-column>
      <el-table-column label="操作" width="96">
        <template #default="{ row }">
          <button class="icon-button" aria-label="编辑" @click="edit(row)">
            <Pencil :size="15" />
          </button>
          <button class="icon-button danger" aria-label="删除" @click="erase(row.id)">
            <Trash2 :size="15" />
          </button>
        </template>
      </el-table-column>
    </el-table>
  </el-dialog>
  <el-dialog v-model="deleteOpen" title="删除分类" width="440px" append-to-body>
    <el-form label-position="top">
      <el-form-item label="关联文档迁移到">
        <el-select v-model="replacementId" clearable placeholder="没有关联文档时可留空">
          <el-option
            v-for="item in categories.filter((item) => item.id !== deletingId)"
            :key="item.id"
            :label="item.name"
            :value="item.id"
          />
        </el-select>
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="deleteOpen = false">取消</el-button>
      <el-button type="danger" :loading="busy" @click="deleteCategory">删除分类</el-button>
    </template>
  </el-dialog>
</template>
