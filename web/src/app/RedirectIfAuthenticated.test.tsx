import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { vi } from 'vitest';
import { RedirectIfAuthenticated } from './RedirectIfAuthenticated';

vi.mock('./AuthProvider', () => ({
  useAuth: () => ({
    me: { id: '1', username: 'alice', email: 'a@b.co', isSystemAdmin: false },
    loading: false,
    refresh: vi.fn(),
    signOut: vi.fn(),
  }),
}));

it('redirects a signed-in visitor away from /sign-in (R9.8 AC4)', () => {
  render(
    <MemoryRouter initialEntries={['/sign-in']}>
      <Routes>
        <Route path="/sign-in" element={<RedirectIfAuthenticated><div>sign-in form</div></RedirectIfAuthenticated>} />
        <Route path="/" element={<div>home</div>} />
      </Routes>
    </MemoryRouter>,
  );
  expect(screen.getByText('home')).toBeInTheDocument();
  expect(screen.queryByText('sign-in form')).toBeNull();
});
