import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { vi } from 'vitest';
import { apiFetch } from '../../lib/api';
import { SignInPage } from './SignInPage';

vi.mock('../../lib/api', () => ({ apiFetch: vi.fn(), ApiError: class extends Error {} }));
const refresh = vi.fn().mockResolvedValue(undefined);
vi.mock('../../app/AuthProvider', () => ({ useAuth: () => ({ me: null, loading: false, refresh, signOut: vi.fn() }) }));

beforeEach(() => {
  vi.mocked(apiFetch).mockReset();
});

it('has email, password, keep-me-signed-in and forgot link (R9.8 AC1)', () => {
  render(<MemoryRouter><SignInPage /></MemoryRouter>);
  expect(screen.getByLabelText('Email')).toBeInTheDocument();
  expect(screen.getByLabelText('Password')).toBeInTheDocument();
  expect(screen.getByLabelText('Keep me signed in')).toBeInTheDocument();
  expect(screen.getByRole('link', { name: /forgot password/i })).toHaveAttribute('href', '/forgot-password');
});

it('sends keepSignedIn true when checked (R2.2)', async () => {
  vi.mocked(apiFetch).mockResolvedValue({});
  const user = userEvent.setup();
  render(<MemoryRouter><SignInPage /></MemoryRouter>);
  await user.type(screen.getByLabelText('Email'), 'a@b.co');
  await user.type(screen.getByLabelText('Password'), 'password1');
  await user.click(screen.getByLabelText('Keep me signed in'));
  await user.click(screen.getByRole('button', { name: 'Sign in' }));
  expect(apiFetch).toHaveBeenCalledWith('/api/auth/login', {
    method: 'POST',
    json: { email: 'a@b.co', password: 'password1', keepSignedIn: true },
  });
});

