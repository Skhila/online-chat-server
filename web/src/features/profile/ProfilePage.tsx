import { useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../../app/AuthProvider';
import { Shell } from '../../app/Shell';
import { ChangePasswordForm } from './ChangePasswordForm';
import { DeleteAccountDialog } from './DeleteAccountDialog';

export function ProfilePage() {
  const { me, refresh } = useAuth();
  const navigate = useNavigate();
  const [deleting, setDeleting] = useState(false);

  async function onDeleted() {
    // The server already cleared the cookie; /api/me now yields 401, which sets me = null.
    try {
      await refresh();
    } finally {
      navigate('/sign-in', { replace: true });
    }
  }

  return (
    <Shell>
      <h1>Profile</h1>
      <p>Username: <strong>{me?.username}</strong></p>
      <ChangePasswordForm />
      <h2>Danger zone</h2>
      {deleting && me ? (
        <DeleteAccountDialog username={me.username} ownedRooms={[]} onDeleted={onDeleted} />
      ) : (
        <button type="button" onClick={() => setDeleting(true)}>Delete account</button>
      )}
    </Shell>
  );
}
