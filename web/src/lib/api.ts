export class ApiError extends Error {
  status: number;
  code: string;
  field?: string;

  constructor(status: number, code: string, message: string, field?: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.field = field;
  }
}

export type Me = { id: string; username: string; email: string; isSystemAdmin: boolean };

function readCookie(name: string): string | undefined {
  const prefix = `${name}=`;
  for (const part of document.cookie.split(';')) {
    const c = part.trim();
    if (c.startsWith(prefix)) return decodeURIComponent(c.slice(prefix.length));
  }
  return undefined;
}

let csrfPromise: Promise<void> | null = null;

/** Fetches the CSRF cookie once (call on boot). */
export function ensureCsrf(): Promise<void> {
  if (!csrfPromise) {
    csrfPromise = fetch('/api/auth/csrf', { credentials: 'same-origin' }).then(
      () => undefined,
      (e) => {
        csrfPromise = null;
        throw e;
      },
    );
  }
  return csrfPromise;
}

type UnauthorizedListener = () => void;
const unauthorizedListeners = new Set<UnauthorizedListener>();

/**
 * Registers a callback for a 401 from any endpoint except those where 401 is an expected answer, not a lost
 * session: the login attempt (INVALID_CREDENTIALS) and the boot `GET /api/me` probe. Returns the unsubscribe.
 */
export function onUnauthorized(listener: UnauthorizedListener): () => void {
  unauthorizedListeners.add(listener);
  return () => {
    unauthorizedListeners.delete(listener);
  };
}

function isExpected401(path: string, method: string): boolean {
  const p = path.split('?')[0];
  return (p === '/api/auth/login' && method === 'POST') || (p === '/api/me' && method === 'GET');
}

export async function apiFetch<T = void>(
  path: string,
  opts: { method?: string; json?: unknown } = {},
): Promise<T> {
  const method = (opts.method ?? 'GET').toUpperCase();
  const headers: Record<string, string> = {};
  if (opts.json !== undefined) headers['Content-Type'] = 'application/json';
  if (method !== 'GET') {
    if (!readCookie('XSRF-TOKEN')) await ensureCsrf();
    const token = readCookie('XSRF-TOKEN');
    if (token) headers['X-XSRF-TOKEN'] = token;
  }
  const res = await fetch(path, {
    method,
    headers,
    credentials: 'same-origin',
    body: opts.json !== undefined ? JSON.stringify(opts.json) : undefined,
  });
  if (res.status === 204) return undefined as T;
  if (res.status === 401 && !isExpected401(path, method)) {
    // The session was revoked elsewhere or expired: let the auth state drop so routing goes to /sign-in.
    unauthorizedListeners.forEach((l) => l());
  }
  if (!res.ok) {
    let code = 'INTERNAL';
    let message = res.statusText || 'Request failed';
    let field: string | undefined;
    try {
      const body = await res.json();
      if (body && typeof body === 'object') {
        if (typeof body.error === 'string') code = body.error;
        if (typeof body.message === 'string') message = body.message;
        if (typeof body.field === 'string') field = body.field;
      }
    } catch {
      // empty or non-JSON error body: keep the defaults
    }
    throw new ApiError(res.status, code, message, field);
  }
  const text = await res.text();
  return (text ? JSON.parse(text) : undefined) as T;
}