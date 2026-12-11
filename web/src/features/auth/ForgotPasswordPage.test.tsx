import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import { vi } from 'vitest';
import { apiFetch } from '../../lib/api';
import { ForgotPasswordPage } from './ForgotPasswordPage';

vi.mock('../../lib/api', () => ({ apiFetch: vi.fn(), ApiError: class extends Error {} }));

it('shows the neutral confirmation after submit (R9.8 AC3)', async () => {
  vi.mocked(apiFetch).mockResolvedValue(undefined);
  const user = userEvent.setup();
  render(<MemoryRouter><ForgotPasswordPage /></MemoryRouter>);
  await user.type(screen.getByLabelText('Email'), 'a@b.co');
  await user.click(screen.getByRole('button', { name: /send reset link/i }));
  expect(await screen.findByText("If an account exists for that email, we've sent a reset link.")).toBeVisible();
  expect(apiFetch).toHaveBeenCalledWith('/api/auth/password/reset-request', { method: 'POST', json: { email: 'a@b.co' } });
});
