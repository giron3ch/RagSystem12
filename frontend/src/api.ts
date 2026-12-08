export class ApiError extends Error {
  constructor(
    public status: number,
    message: string,
    public code?: string,
  ) {
    super(message);
  }
}

export async function api<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers);
  const token = sessionStorage.getItem('rag-token');
  if (token) headers.set('Authorization', `Bearer ${token}`);
  if (options.body && !(options.body instanceof FormData))
    headers.set('Content-Type', 'application/json');
  let response: Response;
  try {
    response = await fetch(`/api${path}`, { ...options, headers });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') throw error;
    throw new ApiError(0, '连接失败，请检查服务是否启动');
  }
  if (response.status === 204) return undefined as T;
  const text = await response.text();
  let data: unknown;
  try {
    data = text ? JSON.parse(text) : undefined;
  } catch {
    throw new ApiError(response.status, '服务返回格式错误');
  }
  if (!response.ok) {
    const detail = data as { message?: string; code?: string } | undefined;
    if (response.status === 401 && path !== '/auth/login')
      window.dispatchEvent(new Event('rag-session-expired'));
    throw new ApiError(response.status, detail?.message || '操作失败，请重试', detail?.code);
  }
  return data as T;
}

export const post = <T>(path: string, body?: unknown) =>
  api<T>(path, { method: 'POST', body: body === undefined ? undefined : JSON.stringify(body) });
export const put = <T>(path: string, body: unknown) =>
  api<T>(path, { method: 'PUT', body: JSON.stringify(body) });
export const patch = <T>(path: string, body: unknown) =>
  api<T>(path, { method: 'PATCH', body: JSON.stringify(body) });
export const remove = (path: string) => api<void>(path, { method: 'DELETE' });

export async function download(path: string, filename: string) {
  const response = await fetch(`/api${path}`, {
    headers: { Authorization: `Bearer ${sessionStorage.getItem('rag-token') || ''}` },
  });
  if (!response.ok) {
    if (response.status === 401) window.dispatchEvent(new Event('rag-session-expired'));
    const error = (await response.json().catch(() => ({ message: '文件下载失败' }))) as {
      message?: string;
    };
    throw new ApiError(response.status, error.message || '文件下载失败');
  }
  const url = URL.createObjectURL(await response.blob());
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  anchor.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
