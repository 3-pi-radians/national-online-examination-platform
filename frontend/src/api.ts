import type { ApiErrorBody } from './types';

const TOKEN_KEY = 'noep.session';

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public details?: Record<string, unknown>) {
    super(message);
  }
}

export interface StoredSession {
  token: string;
  role: 'CANDIDATE' | 'ADMIN' | 'STAFF';
  name: string;
  neid?: string;
  staffCode?: string;
  staffStatus?: string;
  permissions: string[];
  expiresAt: string;
}

export function loadSession(): StoredSession | null {
  try {
    const raw = sessionStorage.getItem(TOKEN_KEY);
    return raw ? (JSON.parse(raw) as StoredSession) : null;
  } catch {
    return null;
  }
}

export function saveSession(s: StoredSession | null) {
  if (s) sessionStorage.setItem(TOKEN_KEY, JSON.stringify(s));
  else sessionStorage.removeItem(TOKEN_KEY);
}

let onUnauthorized: (code: string) => void = () => {};
export function setUnauthorizedHandler(fn: (code: string) => void) {
  onUnauthorized = fn;
}

async function request<T>(method: string, url: string, body?: unknown, headers: Record<string, string> = {}): Promise<T> {
  const session = loadSession();
  const h: Record<string, string> = { Accept: 'application/json', ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  if (session?.token && !url.startsWith('/mock-gateway')) h.Authorization = `Bearer ${session.token}`;
  let res: Response;
  try {
    res = await fetch(url, { method, headers: h, body: body === undefined ? undefined : JSON.stringify(body) });
  } catch {
    throw new ApiError(0, 'NETWORK', 'Cannot reach the server. Check your connection and try again.');
  }
  const text = await res.text();
  const data = text ? JSON.parse(text) : undefined;
  if (!res.ok) {
    const err = (data ?? {}) as Partial<ApiErrorBody>;
    const code = err.code ?? (data?.error ? 'PROVIDER' : 'ERROR');
    if (res.status === 401 && session && !url.includes('/login')) onUnauthorized(code);
    throw new ApiError(res.status, code, err.message ?? data?.error ?? `Request failed (${res.status})`, err.details);
  }
  return data as T;
}

export const api = {
  get: <T,>(url: string) => request<T>('GET', url),
  post: <T,>(url: string, body?: unknown, headers?: Record<string, string>) => request<T>('POST', url, body ?? {}, headers),
  put: <T,>(url: string, body?: unknown) => request<T>('PUT', url, body ?? {}),
  del: <T,>(url: string) => request<T>('DELETE', url),
};

/** Downloads a protected file (documents, attachments) with the session token and saves it. */
export async function downloadFile(url: string, fileName: string) {
  const session = loadSession();
  const res = await fetch(url, { headers: session?.token ? { Authorization: `Bearer ${session.token}` } : {} });
  if (!res.ok) throw new ApiError(res.status, 'DOWNLOAD_FAILED', 'The file could not be downloaded');
  const blob = await res.blob();
  const a = document.createElement('a');
  a.href = URL.createObjectURL(blob);
  a.download = fileName;
  a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
}

/** Reads a browser File as base64 (no data: prefix). */
export function fileToBase64(file: File): Promise<string> {
  return new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).split(',')[1] ?? '');
    r.onerror = () => reject(new Error('Could not read the file'));
    r.readAsDataURL(file);
  });
}

export function newIdempotencyKey(prefix = 'pay') {
  const rnd = crypto.getRandomValues(new Uint8Array(12));
  return `${prefix}-${Array.from(rnd, (b) => b.toString(16).padStart(2, '0')).join('')}`;
}

/** Remembers which workflow a DigiLocker consent belongs to (OAuth 'state' → context). */
export function rememberDigiLocker(state: string, ctx: { kind: 'registration' | 'application'; id: string | number }) {
  sessionStorage.setItem(`noep.dl.${state}`, JSON.stringify(ctx));
}
export function recallDigiLocker(state: string): { kind: 'registration' | 'application'; id: string | number } | null {
  const raw = sessionStorage.getItem(`noep.dl.${state}`);
  return raw ? JSON.parse(raw) : null;
}
export function forgetDigiLocker(state: string) {
  sessionStorage.removeItem(`noep.dl.${state}`);
}
