import { ElMessage } from 'element-plus';

export function report(error: unknown) {
  if (error === 'cancel' || error === 'close') return;
  ElMessage.error(error instanceof Error ? error.message : '操作失败，请重试');
}
export function dateTime(value?: string | null) {
  if (!value) return '—';
  return String(value).replace('T', ' ').slice(0, 16);
}
export function tagsOf(value?: string[] | string): string[] {
  if (Array.isArray(value)) return value;
  if (!value) return [];
  try {
    return JSON.parse(value) as string[];
  } catch {
    return value.split(',').filter(Boolean);
  }
}
export const statusLabels: Record<string, string> = {
  ACTIVE: '启用',
  DISABLED: '停用',
  DELETED: '已删除',
  DRAFT: '草稿',
  PROCESSING: '处理中',
  READY: '待发布',
  FAILED: '失败',
  PUBLISHED: '已发布',
  ARCHIVED: '历史版本',
  PENDING: '待处理',
  RUNNING: '执行中',
  SUCCESS: '成功',
  REJECTED: '已驳回',
  ACCEPTED: '待处理',
  VERIFYING: '待验证',
  COMPLETED: '已完成',
  INSUFFICIENT: '资料不足',
  ERROR: '失败',
  CANCELLED: '已停止',
  SOURCE_ONLY: '参考原文',
};
