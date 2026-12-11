import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { vi } from 'vitest';
import { apiFetch } from '../../lib/api';
import { ResetPasswordPage } from './ResetPasswordPage';

vi.mock('../../lib/api', () => ({ apiFetch: vi.fn(), ApiError: class extends Error {} }));
const refresh = vi.fn().mockResolvedValue(undefined);
vi.mock('../../app/AuthProvider', () => ({ useAuth: () => ({ me: null, loading: false, refresh, signOut: vi.fn() }) }));

it('posts token from the query and enters the app (R1.9 AC3)', async () => {
  vi.mocked(apiFetch).mockResolvedValue(undefined);
  const user = userEvent.setup();
  render(
    <MemoryRouter initialEntries={['/reset-password?token=abc']}>
      <Routes>
        <Route path="/reset-password" element={<ResetPasswordPage />} />
        <Route path="/" element={<div>home</div>} />
      </Routes>
    </MemoryRouter>,
  );
  await user.type(screen.getByLabelText('New password'), 'newpassword1');
  await user.type(screen.getByLabelText('Confirm new password'), 'newpassword1');
  await user.click(screen.getByRole('button', { name: /reset password/i }));
  await waitFor(() => expect(screen.getByText('home')).toBeInTheDocument());
  expect(apiFetch).toHaveBeenCalledWith('/api/auth/password/reset', {
    method: 'POST',
    json: { token: 'abc', newPassword: 'newpassword1' },
  });
  expect(refresh).toHaveBeenCalled();
});
