import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { vi } from 'vitest';
import { apiFetch } from '../lib/api';
import { SessionsPage } from '../features/sessions/SessionsPage';
import { AuthProvider } from './AuthProvider';
import { RequireAuth } from './RequireAuth';

function res(status: number, body?: unknown) {
  const text = body === undefined ? '' : JSON.stringify(body);
  return {
    status,
    ok: status >= 200 && status < 300,
    statusText: '',
    json: async () => JSON.parse(text),
    text: async () => text,
  } as unknown as Response;
}

const me = { id: 'u', username: 'Alice', email: 'a@b.co', isSystemAdmin: false };
const unauthenticated = { error: 'UNAUTHENTICATED', message: 'Authentication required', field: null };
const fetchMock = vi.fn();

beforeEach(() => {
  fetchMock.mockReset();
  vi.stubGlobal('fetch', fetchMock);
  document.cookie = 'XSRF-TOKEN=tok; path=/';
});

afterEach(() => {
  document.cookie = 'XSRF-TOKEN=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/';
  vi.unstubAllGlobals();
});

function renderAt(path: string) {
  render(
    <MemoryRouter initialEntries={[path]}>
      <AuthProvider>
        <Routes>
          <Route path="/sessions" element={<RequireAuth><SessionsPage /></RequireAuth>} />
          <Route path="/sign-in" element={<p>sign-in page</p>} />
        </Routes>
      </AuthProvider>
    </MemoryRouter>,
  );
}

it('a 401 mid-session (session revoked elsewhere) clears auth and lands on /sign-in', async () => {
  fetchMock.mockImplementation(async (path: string) => {
    if (path === '/api/me') return res(200, me);
    if (path === '/api/me/sessions') return res(401, unauthenticated);
    throw new Error(`unexpected ${path}`);
  });
  renderAt('/sessions');
  expect(await screen.findByText('sign-in page')).toBeVisible();
  expect(screen.queryByText('Authentication required')).toBeNull();
});

it('a failed login (401 INVALID_CREDENTIALS) does not clear auth', async () => {
  fetchMock.mockImplementation(async (path: string) => {
    if (path === '/api/me') return res(200, me);
    if (path === '/api/me/sessions') return res(200, []);
    if (path === '/api/auth/login') return res(401, { error: 'INVALID_CREDENTIALS', message: 'Invalid email or password.', field: null });
    throw new Error(`unexpected ${path}`);
  });
  renderAt('/sessions');
  expect(await screen.findByRole('heading', { name: 'Sessions' })).toBeVisible();
  await expect(apiFetch('/api/auth/login', { method: 'POST', json: { email: 'a@b.co', password: 'x' } })).rejects.toMatchObject({
    status: 401,
    code: 'INVALID_CREDENTIALS',
  });
  await new Promise((r) => setTimeout(r, 0));
  expect(screen.getByRole('heading', { name: 'Sessions' })).toBeVisible();
  expect(screen.queryByText('sign-in page')).toBeNull();
});
