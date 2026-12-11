import { vi } from 'vitest';
import { apiFetch, ApiError, onUnauthorized } from './api';

function res(status: number, body?: string, statusText = '') {
  return {
    status,
    ok: status >= 200 && status < 300,
    statusText,
    json: async () => JSON.parse(body ?? ''),
    text: async () => body ?? '',
  } as unknown as Response;
}

const fetchMock = vi.fn();

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  document.cookie = 'XSRF-TOKEN=tok%2B1; path=/';
});

afterEach(() => {
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
  vi.unstubAllGlobals();
});

it('POST sends the CSRF header, content type and JSON body', async () => {
  fetchMock.mockResolvedValue(res(204));
  await apiFetch('/api/x', { method: 'POST', json: { a: 1 } });
  const [path, init] = fetchMock.mock.calls[0];
  expect(path).toBe('/api/x');
  expect(init.method).toBe('POST');
  expect(init.headers['X-XSRF-TOKEN']).toBe('tok+1');
  expect(init.headers['Content-Type']).toBe('application/json');
  expect(init.body).toBe(JSON.stringify({ a: 1 }));
});

it('GET sends neither a CSRF header nor a content type', async () => {
  fetchMock.mockResolvedValue(res(200, '{"ok":true}'));
  await expect(apiFetch('/api/x')).resolves.toEqual({ ok: true });
  const init = fetchMock.mock.calls[0][1];
  expect(init.headers['X-XSRF-TOKEN']).toBeUndefined();
  expect(init.headers['Content-Type']).toBeUndefined();
  expect(init.body).toBeUndefined();
});

it('resolves undefined on 204', async () => {
  fetchMock.mockResolvedValue(res(204));
  await expect(apiFetch('/api/x', { method: 'DELETE' })).resolves.toBeUndefined();
});

it('rejects a 400 envelope with ApiError carrying code and field', async () => {
  fetchMock.mockResolvedValue(res(400, JSON.stringify({ error: 'WRONG_PASSWORD', message: 'Wrong password', field: 'currentPassword' })));
  const err = await apiFetch('/api/x', { method: 'POST', json: {} }).catch((e) => e);
  expect(err).toBeInstanceOf(ApiError);
  expect(err.status).toBe(400);
  expect(err.code).toBe('WRONG_PASSWORD');
  expect(err.field).toBe('currentPassword');
  expect(err.message).toBe('Wrong password');
});

describe('onUnauthorized', () => {
  const unauthenticated = JSON.stringify({ error: 'UNAUTHENTICATED', message: 'Authentication required', field: null });

  it('fires on a 401 from an authenticated endpoint and still rejects', async () => {
    const listener = vi.fn();
    const off = onUnauthorized(listener);
    try {
      fetchMock.mockResolvedValue(res(401, unauthenticated));
      await expect(apiFetch('/api/me/sessions')).rejects.toMatchObject({ status: 401, code: 'UNAUTHENTICATED' });
      await expect(apiFetch('/api/me/sessions?except=current', { method: 'DELETE' })).rejects.toBeInstanceOf(ApiError);
      await expect(apiFetch('/api/me', { method: 'DELETE', json: {} })).rejects.toBeInstanceOf(ApiError);
      expect(listener).toHaveBeenCalledTimes(3);
    } finally {
      off();
    }
  });

  it('does not fire for a failed login or the boot /api/me probe', async () => {
    const listener = vi.fn();
    const off = onUnauthorized(listener);
    try {
      fetchMock.mockResolvedValue(res(401, JSON.stringify({ error: 'INVALID_CREDENTIALS', message: 'Invalid', field: null })));
      await expect(apiFetch('/api/auth/login', { method: 'POST', json: {} })).rejects.toMatchObject({ code: 'INVALID_CREDENTIALS' });
      fetchMock.mockResolvedValue(res(401, unauthenticated));
      await expect(apiFetch('/api/me')).rejects.toMatchObject({ status: 401 });
      expect(listener).not.toHaveBeenCalled();
    } finally {
      off();
    }
  });

  it('does not fire on other errors, nor after unsubscribing', async () => {
    const listener = vi.fn();
    const off = onUnauthorized(listener);
    fetchMock.mockResolvedValue(res(403, JSON.stringify({ error: 'FORBIDDEN', message: 'No', field: null })));
    await expect(apiFetch('/api/x')).rejects.toBeInstanceOf(ApiError);
    off();
    fetchMock.mockResolvedValue(res(401, unauthenticated));
    await expect(apiFetch('/api/x')).rejects.toBeInstanceOf(ApiError);
    expect(listener).not.toHaveBeenCalled();
  });
});

it('maps a non-JSON 500 body to ApiError INTERNAL', async () => {
  fetchMock.mockResolvedValue(res(500, '<html>boom</html>', 'Internal Server Error'));
  const err = await apiFetch('/api/x').catch((e) => e);
  expect(err).toBeInstanceOf(ApiError);
  expect(err.code).toBe('INTERNAL');
  expect(err.status).toBe(500);
});
