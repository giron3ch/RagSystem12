<script setup lang="ts">
import { MessageSquare, MoreHorizontal, Plus, Search } from 'lucide-vue-next';
import type { Conversation, KnowledgeBase } from '../types';

defineProps<{
  bases: KnowledgeBase[];
  conversations: Conversation[];
  filteredConversations: Conversation[];
  currentId: number | null;
  sending: boolean;
  loading: boolean;
}>();
const selectedBases = defineModel<number[]>('selectedBases', { required: true });
const search = defineModel<string>('search', { required: true });
const emit = defineEmits<{
  new: [];
  select: [id: number];
  action: [command: string, conversation: Conversation];
}>();
</script>

<template>
  <aside class="conversation-pane">
    <el-button type="primary" class="new-conversation" :disabled="sending" @click="emit('new')">
      <Plus :size="17" />
      新建会话
    </el-button>
    <div class="pane-label">
      知识库范围
      <button
        class="text-button"
        @click="
          selectedBases = selectedBases.length === bases.length ? [] : bases.map((item) => item.id)
        "
      >
        {{ selectedBases.length === bases.length ? '清空' : '全选' }}
      </button>
    </div>
    <el-checkbox-group v-model="selectedBases" class="knowledge-checks" :disabled="sending">
      <el-checkbox v-for="base in bases" :key="base.id" :value="base.id">
        {{ base.name }}
      </el-checkbox>
    </el-checkbox-group>
    <div v-if="!bases.length && !loading" class="small-empty">暂无开放的知识库</div>
    <div class="pane-label history-label">
      历史会话
      <span>{{ conversations.length }}</span>
    </div>
    <el-input v-model="search" placeholder="搜索会话" clearable class="history-search">
      <template #prefix><Search :size="15" /></template>
    </el-input>
    <div class="conversation-list">
      <div
        v-for="item in filteredConversations"
        :key="item.id"
        class="conversation-item"
        :class="{ selected: currentId === item.id }"
      >
        <button class="conversation-title" :disabled="sending" @click="emit('select', item.id)">
          <MessageSquare :size="16" />
          <span>{{ item.title }}</span>
        </button>
        <el-dropdown trigger="click" @command="(value: string) => emit('action', value, item)">
          <button class="icon-button" :disabled="sending" aria-label="会话操作">
            <MoreHorizontal :size="16" />
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="rename">重命名</el-dropdown-item>
              <el-dropdown-item command="delete">删除</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
      <div v-if="!filteredConversations.length" class="small-empty">暂无会话</div>
    </div>
  </aside>
</template>
