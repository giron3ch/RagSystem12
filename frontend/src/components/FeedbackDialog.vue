<script setup lang="ts">
import { ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { post } from '../api';
import { report } from '../utils';
const open = defineModel<boolean>({ required: true });
const props = defineProps<{ messageId: number | null }>();
const category = ref('内容错误');
const description = ref('');
const busy = ref(false);
watch(open, (value) => {
  if (value) {
    category.value = '内容错误';
    description.value = '';
  }
});
async function submit() {
  if (!description.value.trim()) return void ElMessage.warning('请填写问题描述');
  if (!props.messageId) return;
  busy.value = true;
  try {
    await post('/feedback', {
      messageId: props.messageId,
      category: category.value,
      description: description.value.trim(),
    });
    ElMessage.success('反馈已提交');
    open.value = false;
  } catch (error) {
    report(error);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <el-dialog v-model="open" title="反馈回答问题" width="480px">
    <el-form label-position="top">
      <el-form-item label="问题类型">
        <el-select v-model="category">
          <el-option
            v-for="item in ['内容错误', '答非所问', '来源错误', '内容不完整']"
            :key="item"
            :value="item"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="问题描述">
        <el-input
          v-model="description"
          type="textarea"
          :rows="5"
          maxlength="2000"
          show-word-limit
          placeholder="请描述需要修正的内容"
        />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="open = false">取消</el-button>
      <el-button type="primary" :loading="busy" @click="submit">提交反馈</el-button>
    </template>
  </el-dialog>
</template>
