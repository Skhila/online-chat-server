import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { vi } from 'vitest';
import { apiFetch, ApiError } from '../../lib/api';
import { SessionsPage } from './SessionsPage';

vi.mock('../../lib/api', async () => {
  class ApiError extends Error {
    constructor(public status: number, public code: string, message: string, public field?: string) {
      super(message);
    }
  }
  return { apiFetch: vi.fn(), ApiError };
});
vi.mock('../../app/AuthProvider', () => ({
  useAuth: () => ({ me: { id: 'u', username: 'Alice', email: 'a@b.co', isSystemAdmin: false }, signOut: vi.fn() }),
}));

const sessions = [
  { id: 's1', browser: 'Firefox 120', os: 'Linux', ip: '10.0.0.1', createdAt: '2026-12-01T10:00:00Z', lastSeenAt: '2026-12-02T11:30:00Z', current: false },
  { id: 's2', browser: 'Chrome 130', os: 'Windows 11', ip: '10.0.0.2', createdAt: '2026-12-03T10:00:00Z', lastSeenAt: '2026-12-04T11:30:00Z', current: true },
];

function renderPage() {
  return render(<MemoryRouter><SessionsPage /></MemoryRouter>);
}

beforeEach(() => {
  vi.mocked(apiFetch).mockReset();
  vi.mocked(apiFetch).mockImplementation(async (_path: string, opts?: { method?: string }) => {
    if (!opts?.method || opts.method === 'GET') return structuredClone(sessions) as never;
    return undefined as never;
  });
});

const row = async (text: string) => (await screen.findByText(text)).closest('li') as HTMLElement;

it('marks the requesting browser as This device (R2.4 AC2)', async () => {
  renderPage();
  const current = await row('Chrome 130 · Windows 11');
  expect(within(current).getByText('This device')).toBeVisible();
  expect(within(current).queryByRole('button', { name: 'Revoke' })).toBeNull();
  const other = await row('Firefox 120 · Linux');
  expect(within(other).queryByText('This device')).toBeNull();
  expect(within(other).getByRole('button', { name: 'Revoke' })).toBeVisible();
});

it('shows browser, os, ip and times (R2.4 AC1)', async () => {
  renderPage();
  const other = await row('Firefox 120 · Linux');
  expect(within(other).getByText('10.0.0.1')).toBeVisible();
  expect(within(other).getByText(new Date(sessions[0].createdAt).toLocaleString(), { exact: false })).toBeVisible();
  expect(within(other).getByText(new Date(sessions[0].lastSeenAt).toLocaleString(), { exact: false })).toBeVisible();
});

it('revokes a selected session (R2.5 AC1)', async () => {
  const user = userEvent.setup();
  renderPage();
  const other = await row('Firefox 120 · Linux');
  await user.click(within(other).getByRole('button', { name: 'Revoke' }));
  expect(apiFetch).toHaveBeenCalledWith('/api/me/sessions/s1', { method: 'DELETE' });
  await waitFor(() => expect(screen.queryByText('Firefox 120 · Linux')).toBeNull());
  expect(screen.getByText('Chrome 130 · Windows 11')).toBeVisible();
});

it('signs out all other sessions (R2.5 AC4)', async () => {
  const user = userEvent.setup();
  renderPage();
  await screen.findByText('Chrome 130 · Windows 11');
  await user.click(screen.getByRole('button', { name: 'Sign out all other sessions' }));
  expect(apiFetch).toHaveBeenCalledWith('/api/me/sessions?except=current', { method: 'DELETE' });
});

it('shows an error when revoking fails', async () => {
  const user = userEvent.setup();
  renderPage();
  const other = await row('Firefox 120 · Linux');
  vi.mocked(apiFetch).mockImplementation(async (_p: string, opts?: { method?: string }) => {
    if (opts?.method === 'DELETE') throw new ApiError(500, 'INTERNAL', 'Nope');
    return structuredClone(sessions) as never;
  });
  await user.click(within(other).getByRole('button', { name: 'Revoke' }));
  expect(await screen.findByRole('alert')).toHaveTextContent('Nope');
});
