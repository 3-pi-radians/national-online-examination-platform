import { useState } from 'react';
import { useParams } from 'react-router-dom';
import { api } from '../../api';
import { ErrorAlert, Spinner, useLoad } from '../../components/ui';

interface ConsentRequest { requestId: string; scope: string; accountName: string; digiLockerId: string; maskedMobile: string; decided: boolean; requestedBy: string; dataRequested: string[] }

/** SIMULATED DigiLocker consent screen (stands in for the real DigiLocker website). */
export function MockDigiLockerConsent() {
  const { requestId } = useParams();
  const { data, error, loading } = useLoad(() => api.get<ConsentRequest>(`/mock-gateway/digilocker/requests/${requestId}`), [requestId]);
  const [simulate, setSimulate] = useState('NONE');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<unknown>(null);

  const decide = async (decision: 'ALLOW' | 'DENY') => {
    setBusy(true);
    try {
      const r = await api.post<{ state: string; code?: string; error?: string }>(`/mock-gateway/digilocker/requests/${requestId}/decision`, { decision, simulate });
      const q = new URLSearchParams({ state: r.state, ...(r.code ? { code: r.code } : {}), ...(r.error ? { error: r.error } : {}) });
      window.location.assign(`/digilocker/return?${q}`);
    } catch (e) {
      setErr(e);
      setBusy(false);
    }
  };

  return (
    <div className="external digilocker">
      <div className="external-card">
        <div className="external-head">🔐 DigiLocker · Consent request</div>
        <div className="external-body">
          {loading && <Spinner />}
          <ErrorAlert error={error || err} />
          {data && (
            <>
              <p>Signed in as <b>{data.accountName}</b> <span className="muted small">({data.maskedMobile} · {data.digiLockerId})</span></p>
              <p><b>{data.requestedBy}</b> is requesting access to:</p>
              <ul>{data.dataRequested.map((d) => <li key={d}>{d.replace(/_/g, ' ').toLowerCase()}</li>)}</ul>
              <p className="muted small">Purpose: {data.scope === 'PROFILE' ? 'create your verified examination profile' : 'check your eligibility for an examination application'}. You can revoke this access from your DigiLocker account.</p>
              <label className="field">
                <span className="field-label small">Response scenario</span>
                <select value={simulate} onChange={(e) => setSimulate(e.target.value)}>
                  <option value="NONE">Normal response</option>
                  <option value="PROVIDER_ERROR">DigiLocker error after consent</option>
                  <option value="TIMEOUT">DigiLocker times out</option>
                </select>
              </label>
              {data.decided ? <p className="muted">This request has already been answered.</p> : (
                <div className="row">
                  <button className="btn" style={{ background: '#4c1d95' }} disabled={busy} onClick={() => decide('ALLOW')}>Allow</button>
                  <button className="btn btn-secondary" disabled={busy} onClick={() => decide('DENY')}>Deny</button>
                </div>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
}
