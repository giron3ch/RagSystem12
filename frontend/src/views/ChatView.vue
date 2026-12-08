<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import {
  Bookmark,
  Flag,
  MessageSquare,
  PanelLeft,
  Send,
  Sparkles,
  Square,
  X,
  FileText,
} from 'lucide-vue-next';
import { ElMessage, ElMessageBox } from 'element-plus';
import { api, patch, post, remove } from '../api';
import { dateTime, report } from '../utils';
import type { ChatMessage, Citation, Conversation, KnowledgeBase } from '../types';
import StatusBadge from '../components/StatusBadge.vue';
import CitationPanel from '../components/CitationPanel.vue';
import FeedbackDialog from '../components/FeedbackDialog.vue';
import ConversationPane from '../components/ConversationPane.vue';

const route = useRoute();
const router = useRouter();
const bases = ref<KnowledgeBase[]>([]);
const selectedBases = ref<number[]>([]);
const conversations = ref<Conversation[]>([]);
const currentId = ref<number | null>(null);
const messages = ref<ChatMessage[]>([]);
const question = ref('');
const search = ref('');
const searchResults = ref<Conversation[]>([]);
const citation = ref<Citation | null>(null);
const citationLoading = ref(false);
const loading = ref(false);
const sending = ref(false);
const requestId = ref('');
const feedbackId = ref<number | null>(null);
const feedbackOpen = ref(false);
const messageArea = ref<HTMLElement>();
const modelReady = ref(true);
const narrowViewport = window.matchMedia('(max-width: 600px)');
const isNarrow = ref(narrowViewport.matches);
const conversationOpen = ref(false);
function onViewportChange(event: MediaQueryListEvent) {
  isNarrow.value = event.matches;
  conversationOpen.value = false;
}
async function selectConversation(id: number) {
  if (sending.value) return;
  conversationOpen.value = false;
  await loadConversation(id);
}
let controller: AbortController | null = null;
let serial = 0;
let active = true;
let searchTimer: ReturnType<typeof setTimeout> | undefined;
let searchSequence = 0;
const filteredConversations = computed(() =>
  search.value.trim() ? searchResults.value : conversations.value,
);
watch(search, (value) => {
  clearTimeout(searchTimer);
  const sequence = ++searchSequence;
  if (!value.trim()) {
    searchResults.value = [];
    return;
  }
  searchTimer = setTimeout(async () => {
    try {
      const results = await api<Conversation[]>(
        `/conversations?query=${encodeURIComponent(value.trim())}`,
      );
      if (sequence === searchSequence && active) searchResults.value = results;
    } catch (error) {
      if (active) report(error);
    }
  }, 250);
});
const currentTitle = computed(
  () => conversations.value.find((item) => item.id === currentId.value)?.title || '新会话',
);
async function scrollBottom() {
  await nextTick();
  messageArea.value?.scrollTo({ top: messageArea.value.scrollHeight, behavior: 'smooth' });
}
async function refreshConversations() {
  conversations.value = await api<Conversation[]>('/conversations');
}
async function loadConversation(id: number, force = false) {
  if (sending.value && !force) return;
  const turn = ++serial;
  loading.value = true;
  try {
    const result = await api<ChatMessage[]>(`/conversations/${id}/messages`);
    if (turn !== serial || !active) return;
    currentId.value = id;
    messages.value = result;
    citation.value = null;
    await router.replace({ path: '/chat', query: { conversation: id } });
    await scrollBottom();
  } catch (error) {
    report(error);
  } finally {
    if (turn === serial) loading.value = false;
  }
}
function newConversation() {
  if (sending.value) return;
  conversationOpen.value = false;
  serial++;
  currentId.value = null;
  messages.value = [];
  citation.value = null;
  question.value = '';
  void router.replace('/chat');
}
async function conversationAction(command: string, item: Conversation) {
  if (sending.value) return;
  try {
    if (command === 'rename') {
      const { value } = await ElMessageBox.prompt('会话名称', '重命名', {
        inputValue: item.title,
        inputValidator: (value) => !!value?.trim() || '请输入名称',
        confirmButtonText: '保存',
        cancelButtonText: '取消',
      });
      await patch(`/conversations/${item.id}`, { title: value.trim() });
    } else {
      await ElMessageBox.confirm('删除该会话及其中的问答记录？', '删除会话', {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
      });
      await remove(`/conversations/${item.id}`);
      if (currentId.value === item.id) newConversation();
    }
    await refreshConversations();
  } catch (error) {
    report(error);
  }
}
async function send() {
  const content = question.value.trim();
  if (!content || sending.value) return;
  if (!selectedBases.value.length) return void ElMessage.warning('请选择知识库');
  sending.value = true;
  requestId.value = '';
  try {
    if (!currentId.value) {
      const created = await post<Conversation>('/conversations', { title: content.slice(0, 30) });
      currentId.value = created.id;
      await refreshConversations();
    }
    const id = currentId.value;
    requestId.value = crypto.randomUUID();
    controller = new AbortController();
    messages.value.push({
      id: -Date.now(),
      conversationId: id,
      role: 'USER',
      content,
      status: 'SUCCESS',
      createdAt: new Date().toISOString(),
    });
    question.value = '';
    await scrollBottom();
    const answer = await api<ChatMessage>(`/conversations/${id}/messages`, {
      method: 'POST',
      body: JSON.stringify({
        content,
        knowledgeBaseIds: [...selectedBases.value],
        requestId: requestId.value,
      }),
      signal: controller.signal,
    });
    messages.value.push(answer);
    await scrollBottom();
  } catch (error) {
    if (!controller?.signal.aborted) report(error);
  } finally {
    sending.value = false;
    controller = null;
    if (active) {
      if (currentId.value) await loadConversation(currentId.value, true);
      try {
        await refreshConversations();
      } catch (error) {
        report(error);
      }
    }
  }
}
async function cancel() {
  if (!currentId.value || !requestId.value) return;
  try {
    await post(`/conversations/${currentId.value}/cancel`, { requestId: requestId.value });
  } catch (error) {
    report(error);
  }
}
async function viewCitation(item: Citation) {
  citationLoading.value = true;
  try {
    citation.value = await api<Citation>(`/citations/${item.id}`);
  } catch (error) {
    report(error);
  } finally {
    citationLoading.value = false;
  }
}
async function favorite(message: ChatMessage) {
  try {
    if (message.favorited) await remove(`/favorites/${message.id}`);
    else await post(`/favorites/${message.id}`);
    message.favorited = !message.favorited;
  } catch (error) {
    report(error);
  }
}
function onEnter(event: KeyboardEvent) {
  if (!event.shiftKey && !event.isComposing) {
    event.preventDefault();
    void send();
  }
}
onMounted(async () => {
  narrowViewport.addEventListener('change', onViewportChange);
  loading.value = true;
  try {
    const [knowledge, status] = await Promise.all([
      api<KnowledgeBase[]>('/knowledge-bases'),
      api<{ chatConfigured: boolean }>('/system/status'),
      refreshConversations(),
    ]);
    bases.value = knowledge.filter((item) => item.enabled);
    selectedBases.value = bases.value.map((item) => item.id);
    modelReady.value = status.chatConfigured;
    const id = Number(route.query.conversation);
    if (id && conversations.value.some((item) => item.id === id)) await loadConversation(id);
  } catch (error) {
    report(error);
  } finally {
    loading.value = false;
  }
});
onBeforeUnmount(() => {
  narrowViewport.removeEventListener('change', onViewportChange);
  active = false;
  clearTimeout(searchTimer);
  serial++;
  controller?.abort();
});
</script>

<template>
  <div class="chat-layout">
    <ConversationPane
      v-if="!isNarrow"
      v-model:selected-bases="selectedBases"
      v-model:search="search"
      :bases="bases"
      :conversations="conversations"
      :filtered-conversations="filteredConversations"
      :current-id="currentId"
      :sending="sending"
      :loading="loading"
      @new="newConversation"
      @select="selectConversation"
      @action="conversationAction"
    />
    <el-drawer
      v-else
      v-model="conversationOpen"
      title="会话与知识库"
      direction="ltr"
      size="min(300px, 92vw)"
      class="conversation-drawer"
    >
      <ConversationPane
        v-model:selected-bases="selectedBases"
        v-model:search="search"
        :bases="bases"
        :conversations="conversations"
        :filtered-conversations="filteredConversations"
        :current-id="currentId"
        :sending="sending"
        :loading="loading"
        @new="newConversation"
        @select="selectConversation"
        @action="conversationAction"
      />
    </el-drawer>
    <section class="chat-main">
      <div class="chat-heading">
        <button
          v-if="isNarrow"
          class="icon-button conversation-toggle"
          aria-label="打开会话与知识库"
          :aria-expanded="conversationOpen"
          @click="conversationOpen = true"
        >
          <PanelLeft :size="17" />
          <span>会话</span>
        </button>
        <strong>{{ currentTitle }}</strong>
        <span class="muted">{{ selectedBases.length }} 个知识库</span>
      </div>
      <div ref="messageArea" class="message-area" v-loading="loading">
        <div v-if="!messages.length" class="chat-welcome">
          <span class="welcome-mark"><Sparkles :size="30" /></span>
          <h1>从一个问题开始</h1>
          <p>选择知识库，查找有依据的答案。</p>
          <div class="suggestions">
            <button
              v-for="text in ['什么是混合检索？', '文档发布需要哪些步骤？', '如何配置模型服务？']"
              :key="text"
              @click="question = text"
            >
              <MessageSquare :size="15" />
              {{ text }}
            </button>
          </div>
        </div>
        <article
          v-for="message in messages"
          :key="message.id"
          class="message"
          :class="message.role.toLowerCase()"
        >
          <span v-if="message.role === 'ASSISTANT'" class="assistant-avatar">
            <Sparkles :size="17" />
          </span>
          <div class="message-content">
            <div v-if="message.role === 'ASSISTANT'" class="message-label">
              智能问答管理系统
              <StatusBadge v-if="message.status !== 'SUCCESS'" :status="message.status" />
            </div>
            <div class="message-bubble">{{ message.content }}</div>
            <div v-if="message.citations?.length" class="source-chips">
              <button v-for="item in message.citations" :key="item.id" @click="viewCitation(item)">
                <FileText :size="13" />
                <span>{{ item.label }}. {{ item.title }}</span>
              </button>
            </div>
            <div v-if="message.role === 'ASSISTANT'" class="message-actions">
              <span>{{ dateTime(message.createdAt) }}</span>
              <button
                class="icon-button"
                :class="{ active: message.favorited }"
                :aria-label="message.favorited ? '取消收藏' : '收藏回答'"
                @click="favorite(message)"
              >
                <Bookmark :size="15" :fill="message.favorited ? 'currentColor' : 'none'" />
              </button>
              <button
                class="icon-button"
                aria-label="反馈回答"
                @click="
                  feedbackId = message.id;
                  feedbackOpen = true;
                "
              >
                <Flag :size="15" />
              </button>
            </div>
          </div>
        </article>
        <div v-if="sending" class="generating">
          <span class="assistant-avatar"><Sparkles :size="17" /></span>
          <span class="loading-dots">
            <i />
            <i />
            <i />
          </span>
          <span>正在查找资料并整理回答</span>
        </div>
      </div>
      <div class="composer-wrap">
        <div class="composer">
          <el-input
            v-model="question"
            type="textarea"
            :autosize="{ minRows: 2, maxRows: 6 }"
            placeholder="输入问题，Enter 发送，Shift + Enter 换行"
            resize="none"
            maxlength="4000"
            :disabled="sending"
            @keydown.enter="onEnter"
          />
          <div class="composer-bottom">
            <span>
              {{
                selectedBases.length ? `已选择 ${selectedBases.length} 个知识库` : '请选择知识库'
              }}
            </span>
            <el-button v-if="sending" :disabled="!requestId" @click="cancel">
              <Square :size="14" />
              停止生成
            </el-button>
            <el-button
              v-else
              type="primary"
              :disabled="!question.trim() || !selectedBases.length"
              @click="send"
            >
              <Send :size="16" />
              发送
            </el-button>
          </div>
        </div>
        <p v-if="!modelReady" class="composer-note">模型尚未配置，当前提供相关原文。</p>
      </div>
    </section>
    <aside class="source-pane" :class="{ 'has-source': citation }">
      <button
        v-if="citation"
        class="icon-button source-close"
        aria-label="关闭引用"
        @click="citation = null"
      >
        <X :size="17" />
      </button>
      <CitationPanel :citation="citation" :loading="citationLoading" />
    </aside>
    <FeedbackDialog v-model="feedbackOpen" :message-id="feedbackId" />
  </div>
</template>
