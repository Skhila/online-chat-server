import { useCallback, useEffect, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { useAuth } from '../../app/AuthProvider';
import { Shell } from '../../app/Shell';
import { ChangePasswordForm } from './ChangePasswordForm';
import { DeleteAccountDialog } from './DeleteAccountDialog';

export function ProfilePage() {
  const { me, clearLocal } = useAuth();
  const navigate = useNavigate();
  const [deleting, setDeleting] = useState(false);
  const [returnFocus, setReturnFocus] = useState(false);
  const trigger = useRef<HTMLButtonElement>(null);

  function onDeleted() {
    // The server already cleared the cookie; just drop local state, no further API call.
    clearLocal();
    navigate('/sign-in', { replace: true });
  }

  const onCancel = useCallback(() => {
    setDeleting(false);
    setReturnFocus(true);
  }, []);

  // After Cancel/Escape, focus goes back to the button that opened the dialog.
  useEffect(() => {
    if (!deleting && returnFocus) {
      trigger.current?.focus();
      setReturnFocus(false);
    }
  }, [deleting, returnFocus]);

  return (
    <Shell>
      <h1>Profile</h1>
      <p>Username: <strong>{me?.username}</strong></p>
      <ChangePasswordForm />
      <h2>Danger zone</h2>
      {deleting && me ? (
        <DeleteAccountDialog username={me.username} ownedRooms={[]} onDeleted={onDeleted} onCancel={onCancel} />
      ) : (
        <button type="button" ref={trigger} onClick={() => setDeleting(true)}>Delete account</button>
      )}
    </Shell>
  );
}
