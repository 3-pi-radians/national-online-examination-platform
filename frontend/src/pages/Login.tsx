import { useState, type FormEvent } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../auth';
import { Alert, ErrorAlert, Field } from '../components/ui';

export function Login({ admin = false, staff = false }: { admin?: boolean; staff?: boolean }) {
  const { login, loginStaff, notice, clearNotice } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [loginId, setLoginId] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true);
    setError(null);
    try {
      const s = staff ? await loginStaff(loginId, password) : await login(loginId, password, admin);
      const from = (location.state as { from?: string } | null)?.from;
      navigate(from ?? (s.role === 'ADMIN' ? '/admin' : s.role === 'STAFF' ? '/staff' : '/dashboard'), { replace: true });
    } catch (err) {
      setError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <div style={{ maxWidth: 440, margin: '1rem auto' }}>
      <div className="card">
        <h1>{admin ? 'Administrator login' : staff ? 'Examination staff login' : 'Candidate login'}</h1>
        <p className="muted small">
          {staff ? 'For question setters, moderators, translators, paper reviewers, key custodians and exam-body administrators.'
            : admin ? 'For authorised NEA / examination body officials only.'
            : 'Log in with your NEID or registered e-mail. Identity verification is not repeated – it was completed once at registration.'}
        </p>
        {notice && <Alert kind="warning" onClose={clearNotice}>{notice}</Alert>}
        <ErrorAlert error={error} />
        <form onSubmit={submit}>
          <Field label={admin ? 'Username' : staff ? 'E-mail' : 'NEID or e-mail'}>
            <input value={loginId} onChange={(e) => setLoginId(e.target.value)} autoComplete="username" required autoFocus />
          </Field>
          <Field label="Password">
            <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" required />
          </Field>
          <button className="btn" disabled={busy}>{busy ? 'Signing in…' : 'Log in'}</button>
        </form>
        {staff && <p className="small">Subject expert? <Link to="/staff/apply">Apply as examination staff</Link>.</p>}
        {!admin && !staff && <p className="small">New candidate? <Link to="/register">Register once</Link> to get your NEID.</p>}
      </div>
    </div>
  );
}
