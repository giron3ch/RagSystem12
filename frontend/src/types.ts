export type Role = 'USER' | 'ADMIN' | 'SUPER_ADMIN';

export interface User {
  id: number;
  username: string;
  displayName: string;
  role: Role;
  enabled?: boolean;
  disabledReason?: string;
  createdAt?: string;
  knowledgeBaseIds?: number[];
}

export interface KnowledgeBase {
  id: number;
  name: string;
  description: string;
  enabled: boolean;
  ownerId: number;
  documentCount?: number;
  publishedCount?: number;
  createdAt?: string;
}

export interface Category {
  id: number;
  knowledgeBaseId: number;
  name: string;
  parentId: number | null;
}
export interface Tag {
  id: number;
  knowledgeBaseId: number;
  name: string;
}
export interface Chunk {
  id: number;
  ordinalNo: number;
  heading: string;
  content: string;
  positionLabel: string;
}
export interface DocumentVersion {
  id: number;
  documentId: number;
  versionNo: number;
  content: string;
  changeNote: string;
  status: string;
  indexMode?: string;
  createdAt: string;
  publishedAt?: string;
  chunks?: Chunk[];
  fileAvailable?: boolean;
  filename?: string;
  fileName?: string;
  fileSize?: number;
}
export interface KnowledgeDocument {
  id: number;
  knowledgeBaseId: number;
  title: string;
  description: string;
  filename?: string;
  status: string;
  categoryId: number | null;
  tags: string[] | string;
  currentVersionId: number | null;
  latestVersionId?: number;
  latestVersionNo?: number;
  latestStatus?: string;
  latestVersionStatus?: string;
  indexMode?: string;
  chunkCount?: number;
  versionStatus?: string;
  createdAt: string;
  versions?: DocumentVersion[];
}
export interface Conversation {
  id: number;
  title: string;
  createdAt: string;
  updatedAt: string;
}
export interface Citation {
  id: number;
  messageId: number;
  chunkId: number;
  documentId: number;
  versionId: number;
  label: number;
  title: string;
  versionNo: number;
  positionLabel: string;
  content: string;
  score: number;
}
export interface ChatMessage {
  id: number;
  messageId?: number;
  conversationId: number;
  role: 'USER' | 'ASSISTANT';
  content: string;
  status: string;
  createdAt: string;
  elapsedMs?: number;
  citations?: Citation[];
  favorite?: boolean;
  favorited?: boolean;
}
export interface FeedbackEvent {
  id: number;
  action: string;
  note: string;
  createdAt: string;
  actorName?: string;
  displayName?: string;
}
export interface Feedback {
  id: number;
  userId: number;
  messageId: number;
  category: string;
  description: string;
  status: string;
  adminNote?: string;
  documentId?: number | null;
  targetVersionId?: number | null;
  createdAt: string;
  updatedAt: string;
  answerContent?: string;
  messageContent?: string;
  userName?: string;
  displayName?: string;
  events?: FeedbackEvent[];
}
export interface IndexTask {
  id: number;
  versionId: number;
  status: string;
  errorMessage?: string;
  chunkCount: number;
  startedAt?: string;
  completedAt?: string;
  createdAt: string;
  title?: string;
  documentTitle?: string;
}
export interface SystemError {
  id: number;
  category: string;
  message: string;
  requestId: string;
  resolved: boolean;
  createdAt: string;
}
export interface OperationLog {
  id: number;
  actorId: number;
  actorName?: string;
  displayName?: string;
  action: string;
  target: string;
  detail: string;
  createdAt: string;
}
export interface ModelSettings {
  chatBaseUrl: string;
  chatModel: string;
  embeddingBaseUrl: string;
  embeddingModel: string;
  embeddingDimensions: number;
  topK: number;
  similarityThreshold: number;
  temperature: number;
  maxTokens: number;
  chunkSize: number;
  chunkOverlap: number;
  chatConfigured: boolean;
  embeddingConfigured: boolean;
}
export interface Statistics {
  totalQuestions: number;
  successCount: number;
  insufficientCount: number;
  errorCount: number;
  sourceOnlyCount: number;
  cancelledCount: number;
  userCount: number;
  documentCount: number;
  publishedCount: number;
  pendingFeedback: number;
  trend: { date: string; total: number }[];
  knowledgeUsage: {
    id: number;
    name: string;
    total: number;
    documentCount: number;
    chunkCount: number;
    citationCount: number;
  }[];
  feedbackCounts: { status: string; total: number }[];
  performance: { averageMs: number; p95Ms: number };
}
