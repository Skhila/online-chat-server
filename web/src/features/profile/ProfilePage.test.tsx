import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { vi } from 'vitest';
import { apiFetch } from '../../lib/api';
import { DeleteAccountDialog } from './DeleteAccountDialog';
import { ProfilePage } from './ProfilePage';

vi.mock('../../lib/api', async () => {
  class ApiError extends Error {
    constructor(public status: number, public code: string, message: string, public field?: string) {
      super(message);
    }
  }
  return { apiFetch: vi.fn(), ApiError };
});
const clearLocal = vi.fn();
vi.mock('../../app/AuthProvider', () => ({
  useAuth: () => ({ me: { id: 'u', username: 'Alice', email: 'a@b.co', isSystemAdmin: false }, signOut: vi.fn(), refresh: vi.fn(), clearLocal }),
}));

beforeEach(() => {
  clearLocal.mockReset();
  vi.mocked(apiFetch).mockReset();
  vi.mocked(apiFetch).mockResolvedValue(undefined as never);
});

it('renders the username read-only (R1.3 AC4)', () => {
  render(<MemoryRouter><ProfilePage /></MemoryRouter>);
  expect(screen.getByText('Alice', { selector: ':not(a)' })).toBeVisible();
  for (const input of screen.queryAllByRole('textbox')) expect(input).not.toHaveValue('Alice');
});

it('delete dialog names owned rooms and needs exact username (R1.11 AC7)', async () => {
  const user = userEvent.setup();
  const onDeleted = vi.fn();
  render(<DeleteAccountDialog username="Alice" ownedRooms={['general', 'dev']} onDeleted={onDeleted} onCancel={vi.fn()} />);
  expect(screen.getByText('general')).toBeVisible();
  expect(screen.getByText('dev')).toBeVisible();
  const submit = screen.getByRole('button', { name: 'Delete my account' });
  await user.type(screen.getByLabelText('Password'), 'secret-pass');
  await user.type(screen.getByLabelText(/Type your username/), 'alice');
  expect(submit).toBeDisabled();
  await user.clear(screen.getByLabelText(/Type your username/));
  await user.type(screen.getByLabelText(/Type your username/), 'Alice');
  expect(submit).toBeEnabled();
  await user.click(submit);
  expect(apiFetch).toHaveBeenCalledWith('/api/me', { method: 'DELETE', json: { password: 'secret-pass', confirmation: 'Alice' } });
  await waitFor(() => expect(onDeleted).toHaveBeenCalled());
});

it('says the account owns no rooms when the list is empty', () => {
  render(<DeleteAccountDialog username="Alice" ownedRooms={[]} onDeleted={vi.fn()} onCancel={vi.fn()} />);
  expect(screen.getByText(/owns no rooms/i)).toBeVisible();
});

it('change password posts current and new (R1.8)', async () => {
  const user = userEvent.setup();
  render(<MemoryRouter><ProfilePage /></MemoryRouter>);
  await user.type(screen.getByLabelText('Current password'), 'old-password');
  await user.type(screen.getByLabelText('New password'), 'new-password1');
  await user.type(screen.getByLabelText('Confirm new password'), 'new-password1');
  await user.click(screen.getByRole('button', { name: 'Change password' }));
  expect(apiFetch).toHaveBeenCalledWith('/api/auth/password/change', {
    method: 'POST',
    json: { currentPassword: 'old-password', newPassword: 'new-password1' },
  });
});

it('after deleting the account clears local auth and lands on /sign-in', async () => {
  const user = userEvent.setup();
  render(
    <MemoryRouter initialEntries={['/profile']}>
      <Routes>
        <Route path="/profile" element={<ProfilePage />} />
        <Route path="/sign-in" element={<p>sign-in page</p>} />
      </Routes>
    </MemoryRouter>,
  );
  await user.click(screen.getByRole('button', { name: 'Delete account' }));
  await user.type(screen.getByLabelText('Password'), 'secret-pass');
  await user.type(screen.getByLabelText(/Type your username/), 'Alice');
  await user.click(screen.getByRole('button', { name: 'Delete my account' }));
  expect(apiFetch).toHaveBeenCalledWith('/api/me', { method: 'DELETE', json: { password: 'secret-pass', confirmation: 'Alice' } });
  expect(await screen.findByText('sign-in page')).toBeVisible();
  expect(clearLocal).toHaveBeenCalledTimes(1);
});

it.each([
  ['the Cancel button', async (user: ReturnType<typeof userEvent.setup>) => user.click(screen.getByRole('button', { name: 'Cancel' }))],
  ['Escape', async (user: ReturnType<typeof userEvent.setup>) => user.keyboard('{Escape}')],
])('closes the delete dialog with %s and restores the trigger button', async (_how, close) => {
  const user = userEvent.setup();
  render(<MemoryRouter><ProfilePage /></MemoryRouter>);
  await user.click(screen.getByRole('button', { name: 'Delete account' }));
  expect(screen.getByRole('dialog')).toBeVisible();
  await user.type(screen.getByLabelText('Password'), 'secret-pass');
  await close(user);
  expect(screen.queryByRole('dialog')).toBeNull();
  const trigger = screen.getByRole('button', { name: 'Delete account' });
  expect(trigger).toBeVisible();
  expect(trigger).toHaveFocus();
  expect(apiFetch).not.toHaveBeenCalled();
});
