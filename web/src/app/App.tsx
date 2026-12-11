import { Route, Routes } from 'react-router-dom';
import { AuthProvider } from './AuthProvider';
import { RedirectIfAuthenticated } from './RedirectIfAuthenticated';
import { RequireAuth } from './RequireAuth';
import { Shell } from './Shell';
import { ForgotPasswordPage } from '../features/auth/ForgotPasswordPage';
import { RegisterPage } from '../features/auth/RegisterPage';
import { ResetPasswordPage } from '../features/auth/ResetPasswordPage';
import { SignInPage } from '../features/auth/SignInPage';

function Placeholder({ title }: { title: string }) {
  return (
    <Shell>
      <h1>{title}</h1>
    </Shell>
  );
}

export function App() {
  return (
    <AuthProvider>
      <Routes>
        <Route path="/sign-in" element={<RedirectIfAuthenticated><SignInPage /></RedirectIfAuthenticated>} />
        <Route path="/register" element={<RedirectIfAuthenticated><RegisterPage /></RedirectIfAuthenticated>} />
        <Route path="/forgot-password" element={<RedirectIfAuthenticated><ForgotPasswordPage /></RedirectIfAuthenticated>} />
        <Route path="/reset-password" element={<ResetPasswordPage />} />
        <Route path="/" element={<RequireAuth><Placeholder title="Chat" /></RequireAuth>} />
        <Route path="/sessions" element={<RequireAuth><Placeholder title="Sessions" /></RequireAuth>} />
        <Route path="/profile" element={<RequireAuth><Placeholder title="Profile" /></RequireAuth>} />
      </Routes>
    </AuthProvider>
  );
}