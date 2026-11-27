import { useEffect, useRef, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { api, forgetDigiLocker, recallDigiLocker } from '../api';
import { ErrorAlert, setFlash, Spinner } from '../components/ui';

/** OAuth-style return point from DigiLocker: exchanges code/state through the NOEP backend. */
export function DigiLockerReturn() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const [error, setError] = useState<unknown>(null);
  const done = useRef(false);

  useEffect(() => {
    if (done.current) return;
    done.current = true;
    const state = params.get('state') ?? '';
    const ctx = recallDigiLocker(state);
    if (!ctx) {
      setError(new Error('This DigiLocker response does not belong to an active request in this browser.'));
      return;
    }
    forgetDigiLocker(state);
    const body = { state, code: params.get('code') ?? undefined, error: params.get('error') ?? undefined };
    const url = ctx.kind === 'registration'
      ? `/api/registration/${ctx.id}/digilocker/callback`
      : `/api/applications/${ctx.id}/documents/callback`;
    const back = ctx.kind === 'registration' ? '/register' : `/applications/${ctx.id}?view=documents`;
    api.post(url, body)
      .then(() => {
        setFlash('success', ctx.kind === 'registration' ? 'Verified profile received from DigiLocker. Please review it.' : 'Documents retrieved from DigiLocker.');
        navigate(back, { replace: true });
      })
      .catch((e) => {
        setFlash('error', e.message ?? 'DigiLocker request failed');
        navigate(back, { replace: true });
      });
  }, [params, navigate]);

  return <div className="card">{error ? <ErrorAlert error={error} /> : <Spinner label="Completing DigiLocker request…" />}</div>;
}
