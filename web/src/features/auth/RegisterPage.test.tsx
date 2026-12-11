import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { vi } from 'vitest';
import { apiFetch, ApiError } from '../../lib/api';
import { RegisterPage } from './RegisterPage';

vi.mock('../../lib/api', async () => {
  class ApiError extends Error {
    constructor(public status: number, public code: string, message: string, public field?: string) {
      super(message);
    }
  }
  return { apiFetch: vi.fn(), ApiError };
});

async function fill(confirm: string) {
  const user = userEvent.setup();
  render(<MemoryRouter><RegisterPage /></MemoryRouter>);
  await user.type(screen.getByLabelText('Email'), 'a@b.co');
  await user.type(screen.getByLabelText('Username'), 'alice');
  await user.type(screen.getByLabelText('Password'), 'password1');
  await user.type(screen.getByLabelText('Confirm password'), confirm);
  await user.click(screen.getByRole('button', { name: 'Register' }));
}

beforeEach(() => {
  vi.mocked(apiFetch).mockReset();
});

it('blocks submission on password mismatch (R1.1 AC4)', async () => {
  await fill('different1');
  expect(apiFetch).not.toHaveBeenCalled();
  expect(await screen.findByText(/do not match/i)).toBeVisible();
});

it('shows server 409 under the username field', async () => {
  vi.mocked(apiFetch).mockImplementation(() => Promise.reject(new ApiError(409, 'USERNAME_TAKEN', 'Username already taken', 'username')));
  await fill('password1');
  const msg = await screen.findByText('Username already taken');
  await waitFor(() => expect(screen.getByLabelText('Username')).toHaveAccessibleDescription('Username already taken'));
  expect(msg).toBeVisible();
});


