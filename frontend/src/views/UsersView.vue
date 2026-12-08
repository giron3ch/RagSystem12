<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import { Plus, Search, Users, RefreshCw } from 'lucide-vue-next';
import { api, patch, post } from '../api';
import { auth, roleLabel } from '../auth';
import { dateTime, report } from '../utils';
import type { KnowledgeBase, Role, User } from '../types';
import StatusBadge from '../components/StatusBadge.vue';
const users = ref<User[]>([]);
const bases = ref<KnowledgeBase[]>([]);
const search = ref('');
const role = ref('');
const page = ref(1);
const loading = ref(false);
const saving = ref(false);
const open = ref(false);
const editingId = ref<number | null>(null);
const form = reactive({
  username: '',
  displayName: '',
  role: 'USER' as Role,
  password: '',
  enabled: true,
  disabledReason: '',
  knowledgeBaseIds: [] as number[],
});
const filtered = computed(() =>
  users.value.filter(
    (item) =>
      (!role.value || item.role === role.value) &&
      `${item.username} ${item.displayName}`.toLowerCase().includes(search.value.toLowerCase()),
  ),
);
async function load() {
  loading.value = true;
  try {
    users.value = await api<User[]>('/admin/users');
  } catch (error) {
    report(error);
  } finally {
    loading.value = false;
  }
}
function edit(user?: User) {
  editingId.value = user?.id || null;
  Object.assign(form, {
    username: user?.username || '',
    displayName: user?.displayName || '',
    role: user?.role || 'USER',
    password: '',
    enabled: user?.enabled ?? true,
    disabledReason: user?.disabledReason || '',
    knowledgeBaseIds: [...(user?.knowledgeBaseIds || [])],
  });
  open.value = true;
}
async function save() {
  if (!form.displayName.trim()) return void ElMessage.warning('请填写昵称');
  if (editingId.value && !form.enabled && !form.disabledReason.trim())
    return void ElMessage.warning('请填写停用原因');
  saving.value = true;
  try {
    if (editingId.value)
      await patch(`/admin/users/${editingId.value}`, {
        ...(auth.isSuperAdmin.value ? { displayName: form.displayName } : {}),
        enabled: form.enabled,
        disabledReason: form.disabledReason,
        ...(auth.isSuperAdmin.value && form.role === 'ADMIN'
          ? { knowledgeBaseIds: form.knowledgeBaseIds }
          : {}),
      });
    else
      await post('/admin/users', {
        username: form.username.trim(),
        displayName: form.displayName.trim(),
        password: form.password,
        role: form.role,
      });
    await load();
    open.value = false;
    ElMessage.success('账号已保存');
  } catch (error) {
    report(error);
  } finally {
    saving.value = false;
  }
}
async function resetPassword() {
  if (!editingId.value) return;
  try {
    const { value } = await ElMessageBox.prompt('请输入新密码', '重置密码', {
      inputType: 'password',
      inputValidator: (value) => (!!value && value.length >= 8) || '密码至少 8 位',
      confirmButtonText: '重置',
      cancelButtonText: '取消',
    });
    await post(`/admin/users/${editingId.value}/password`, { password: value });
    ElMessage.success('密码已重置');
  } catch (error) {
    report(error);
  }
}
onMounted(async () => {
  await load();
  if (auth.isSuperAdmin.value) {
    try {
      bases.value = await api<KnowledgeBase[]>('/knowledge-bases');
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
        <h1>账号管理</h1>
      </div>
      <el-button v-if="auth.isSuperAdmin.value" type="primary" @click="edit()">
        <Plus :size="17" />
        创建账号
      </el-button>
    </div>
    <section class="panel">
      <div class="filter-bar">
        <el-input
          v-model="search"
          clearable
          class="search-input"
          placeholder="搜索账号或昵称"
          @input="page = 1"
        >
          <template #prefix><Search :size="16" /></template>
        </el-input>
        <el-select
          v-if="auth.isSuperAdmin.value"
          v-model="role"
          placeholder="全部角色"
          clearable
          @change="page = 1"
        >
          <el-option label="普通用户" value="USER" />
          <el-option label="管理员" value="ADMIN" />
          <el-option label="超级管理员" value="SUPER_ADMIN" />
        </el-select>
        <button class="icon-button filter-refresh" aria-label="刷新账号" @click="load">
          <RefreshCw :size="17" />
        </button>
      </div>
      <el-table v-loading="loading" :data="filtered.slice((page - 1) * 10, page * 10)">
        <el-table-column label="用户" min-width="220">
          <template #default="{ row }">
            <div class="table-user">
              <span class="avatar">{{ row.displayName?.slice(0, 1) }}</span>
              <span>
                <strong>{{ row.displayName }}</strong>
                <small>{{ row.username }}</small>
              </span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="角色" width="140">
          <template #default="{ row }">
            <span class="role-pill">{{ roleLabel(row.role) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <StatusBadge :status="row.enabled ? 'ACTIVE' : 'DISABLED'" />
          </template>
        </el-table-column>
        <el-table-column
          prop="disabledReason"
          label="停用原因"
          min-width="160"
          show-overflow-tooltip
        />
        <el-table-column label="创建时间" min-width="160">
          <template #default="{ row }">{{ dateTime(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button v-if="row.role !== 'SUPER_ADMIN'" link type="primary" @click="edit(row)">
              编辑
            </el-button>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <template #empty>
          <div class="table-empty">
            <Users :size="30" />
            <span>暂无账号</span>
          </div>
        </template>
      </el-table>
      <div class="pagination">
        <el-pagination
          v-model:current-page="page"
          :total="filtered.length"
          :page-size="10"
          layout="total, prev, pager, next"
        />
      </div>
    </section>
    <el-dialog v-model="open" :title="editingId ? '编辑账号' : '创建账号'" width="500px">
      <el-form label-position="top">
        <el-form-item label="账号">
          <el-input
            v-model="form.username"
            :disabled="!!editingId"
            maxlength="32"
            autocomplete="off"
          />
        </el-form-item>
        <el-form-item label="昵称">
          <el-input
            v-model="form.displayName"
            maxlength="50"
            :disabled="!!editingId && !auth.isSuperAdmin.value"
          />
        </el-form-item>
        <el-form-item label="角色">
          <el-select v-model="form.role" :disabled="!!editingId">
            <el-option label="普通用户" value="USER" />
            <el-option v-if="auth.isSuperAdmin.value" label="管理员" value="ADMIN" />
            <el-option v-if="form.role === 'SUPER_ADMIN'" label="超级管理员" value="SUPER_ADMIN" />
          </el-select>
        </el-form-item>
        <el-form-item v-if="!editingId" label="初始密码">
          <el-input
            v-model="form.password"
            type="password"
            show-password
            autocomplete="new-password"
            placeholder="8–72 位密码"
          />
        </el-form-item>
        <template v-else>
          <el-form-item label="账号启用">
            <el-switch v-model="form.enabled" :disabled="editingId === auth.user.value?.id" />
          </el-form-item>
          <el-form-item v-if="!form.enabled" label="停用原因">
            <el-input v-model="form.disabledReason" type="textarea" :rows="3" maxlength="300" />
          </el-form-item>
          <el-form-item
            v-if="auth.isSuperAdmin.value && form.role === 'ADMIN'"
            label="管理的知识库"
          >
            <el-select v-model="form.knowledgeBaseIds" multiple filterable>
              <el-option v-for="base in bases" :key="base.id" :value="base.id" :label="base.name" />
            </el-select>
          </el-form-item>
        </template>
      </el-form>
      <template #footer>
        <el-button
          v-if="editingId && auth.isSuperAdmin.value"
          type="danger"
          plain
          @click="resetPassword"
        >
          重置密码
        </el-button>
        <el-button @click="open = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>
