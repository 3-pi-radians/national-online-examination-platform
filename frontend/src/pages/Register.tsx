import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import { api, rememberDigiLocker } from '../api';
import { Alert, ErrorAlert, Field, Spinner, Stepper, fmtDate, takeFlash } from '../components/ui';
import type { RegistrationSession } from '../types';

const STEPS = ['Your details', 'Aadhaar OTP', 'DigiLocker profile', 'Review & create profile', 'NEID issued'];
const REG_KEY = 'noep.registration';

interface Persona { identityNumber: string; name: string; scenario: string }

export function Register() {
  const navigate = useNavigate();
  const [reg, setReg] = useState<RegistrationSession | null>(null);
  const [neid, setNeid] = useState<{ neid: string; name: string } | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [flash] = useState(() => takeFlash());
  const [personas, setPersonas] = useState<Persona[]>([]);

  // step 1 fields
  const [mobile, setMobile] = useState('');
  const [email, setEmail] = useState('');
  const [identityNumber, setIdentityNumber] = useState('');
  const [consent, setConsent] = useState(false);
  // step 2
  const [otp, setOtp] = useState('');
  // step 4
  const [category, setCategory] = useState('GEN');
  const [pwd, setPwd] = useState(false);
  const [password, setPassword] = useState('');
  const [password2, setPassword2] = useState('');
  const [confirm, setConfirm] = useState(false);
  const [terms, setTerms] = useState(false);
  const [notify, setNotify] = useState(true);

  useEffect(() => {
    api.get<{ personas?: Persona[] }>('/mock-gateway/info').then((i) => setPersonas(i.personas ?? [])).catch(() => {});
    const id = sessionStorage.getItem(REG_KEY);
    if (!id) { setLoading(false); return; }
    api.get<RegistrationSession>(`/api/registration/${id}`)
      .then((s) => (s.status === 'FAILED' || s.status === 'COMPLETED' ? sessionStorage.removeItem(REG_KEY) : setReg(s)))
      .catch(() => sessionStorage.removeItem(REG_KEY))
      .finally(() => setLoading(false));
  }, []);

  const step = neid ? 4 : !reg ? 0 : reg.status === 'OTP_SENT' ? 1 : reg.status === 'OTP_VERIFIED' ? 2 : 3;

  const run = async (fn: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    try { await fn(); } catch (e) { setError(e); } finally { setBusy(false); }
  };

  const start = (e: FormEvent) => {
    e.preventDefault();
    run(async () => {
      const s = await api.post<RegistrationSession>('/api/registration', { mobile, email, identityNumber, consentToVerification: consent });
      sessionStorage.setItem(REG_KEY, s.registrationId);
      setIdentityNumber('');
      setReg(s);
    });
  };

  const verify = (e: FormEvent) => {
    e.preventDefault();
    run(async () => setReg(await api.post<RegistrationSession>(`/api/registration/${reg!.registrationId}/verify-otp`, { otp })));
  };

  const connectDigiLocker = () => run(async () => {
    const a = await api.post<{ authorizationUrl: string; state: string }>(`/api/registration/${reg!.registrationId}/digilocker/authorize`);
    rememberDigiLocker(a.state, { kind: 'registration', id: reg!.registrationId });
    navigate(a.authorizationUrl);
  });

  const complete = (e: FormEvent) => {
    e.preventDefault();
    if (password !== password2) { setError(new Error('The two passwords do not match')); return; }
    run(async () => {
      const r = await api.post<{ neid: string; name: string }>(`/api/registration/${reg!.registrationId}/complete`,
        { confirmProfile: confirm, category, pwd, password, acceptTerms: terms, notificationConsent: notify });
      sessionStorage.removeItem(REG_KEY);
      setNeid(r);
    });
  };

  const restart = () => { sessionStorage.removeItem(REG_KEY); setReg(null); setError(null); setOtp(''); };

  if (loading) return <Spinner />;
  return (
    <div style={{ maxWidth: 760, margin: '0 auto' }}>
      <h1>One-time registration</h1>
      <p className="muted">Verify your identity once to receive a permanent National Examination ID (NEID). You will never repeat this for later logins or applications.</p>
      <Stepper steps={STEPS} current={step} />
      {flash && <Alert kind={flash.kind}>{flash.message}</Alert>}
      <ErrorAlert error={error} />

      {step === 0 && (
        <form className="card" onSubmit={start}>
          <h2>Your contact details and identity</h2>
          <div className="grid grid-2">
            <Field label="Mobile number" hint="OTP-verified contact for exam alerts">
              <input value={mobile} onChange={(e) => setMobile(e.target.value.replace(/\D/g, ''))} maxLength={10} inputMode="numeric" required />
            </Field>
            <Field label="E-mail">
              <input type="email" value={email} onChange={(e) => setEmail(e.target.value)} required />
            </Field>
          </div>
          <Field label="Aadhaar number" hint="Used only to request the OTP; it is never stored.">
            <input value={identityNumber} onChange={(e) => setIdentityNumber(e.target.value.replace(/\D/g, ''))} maxLength={12} inputMode="numeric" required autoComplete="off" />
          </Field>
          {personas.length > 0 && (
            <details className="small" style={{ marginBottom: '1rem' }}>
              <summary>Sample identities</summary>
              <p className="muted">Any other 12-digit number starting with 9999 also works: it resolves to a generated sample graduate.</p>
              <table><tbody>{personas.filter((p) => !p.scenario.includes('seed')).map((p) => (
                <tr key={p.identityNumber}>
                  <td><button type="button" className="link mono" onClick={() => setIdentityNumber(p.identityNumber)}>{p.identityNumber}</button></td>
                  <td>{p.name}</td><td className="muted">{p.scenario}</td>
                </tr>))}</tbody></table>
            </details>
          )}
          <label className="check">
            <input type="checkbox" checked={consent} onChange={(e) => setConsent(e.target.checked)} />
            <span>I consent to Aadhaar-based OTP authentication by UIDAI to verify my identity for one-time NOEP registration (DPDP Act, 2023). Only a Yes/No result and a masked reference are kept.</span>
          </label>
          <button className="btn" disabled={busy || !consent}>{busy ? 'Requesting OTP…' : 'Send OTP'}</button>
        </form>
      )}

      {step === 1 && reg && (
        <form className="card" onSubmit={verify}>
          <h2>Enter the OTP</h2>
          <p>An OTP was sent by UIDAI to the mobile number linked with your Aadhaar ({reg.maskedMobile}).</p>
          {reg.devHint && <Alert kind="info" title="OTP sent">{reg.devHint}</Alert>}
          <Field label="6-digit OTP" hint={reg.otpExpiresAt ? `Valid until ${fmtDate(reg.otpExpiresAt)}` : undefined}>
            <input value={otp} onChange={(e) => setOtp(e.target.value.replace(/\D/g, ''))} maxLength={6} inputMode="numeric" autoFocus required autoComplete="one-time-code" />
          </Field>
          <div className="row">
            <button className="btn" disabled={busy || otp.length !== 6}>{busy ? 'Verifying…' : 'Verify OTP'}</button>
            <button type="button" className="link" onClick={restart}>Start again</button>
          </div>
        </form>
      )}

      {step === 2 && reg && (
        <div className="card">
          <h2>Fetch your verified profile from DigiLocker</h2>
          <Alert kind="success" title="Identity verified">Verification reference {reg.verificationRef} · {reg.maskedIdentityRef}</Alert>
          <p>Aadhaar OTP only confirms your identity. To create your profile, NOEP needs your verified name, date of birth and gender from DigiLocker. You will be asked for consent there.</p>
          <div className="row">
            <button className="btn" disabled={busy} onClick={connectDigiLocker}>{busy ? 'Opening DigiLocker…' : 'Continue with DigiLocker'}</button>
            <button className="link" onClick={restart}>Start again</button>
          </div>
        </div>
      )}

      {step === 3 && reg?.profile && (
        <form className="card" onSubmit={complete}>
          <h2>Review your verified profile</h2>
          <dl className="kv">
            <dt>Name</dt><dd>{reg.profile.name}</dd>
            <dt>Date of birth</dt><dd>{fmtDate(reg.profile.dateOfBirth, false)}</dd>
            <dt>Gender</dt><dd>{({ M: 'Male', F: 'Female', T: 'Transgender' } as Record<string, string>)[reg.profile.gender] ?? reg.profile.gender}</dd>
            <dt>Identity reference</dt><dd className="mono">{reg.profile.maskedIdentityRef}</dd>
            <dt>Source</dt><dd>{reg.profile.source}</dd>
            <dt>Mobile / e-mail</dt><dd>{reg.maskedMobile} · {reg.maskedEmail}</dd>
          </dl>
          <p className="muted small">These details come from DigiLocker and cannot be edited here. If something is wrong, correct it at the issuing authority.</p>
          <h3>Category and accessibility</h3>
          <div className="grid grid-2">
            <Field label="Category" hint="Supporting certificates are fetched from DigiLocker when you apply">
              <select value={category} onChange={(e) => setCategory(e.target.value)}>
                <option value="GEN">General (UR)</option><option value="OBC">OBC (Non-creamy layer)</option>
                <option value="EWS">EWS</option><option value="SC">SC</option><option value="ST">ST</option>
              </select>
            </Field>
            <label className="check" style={{ marginTop: '1.6rem' }}>
              <input type="checkbox" checked={pwd} onChange={(e) => setPwd(e.target.checked)} />
              <span>I am a person with benchmark disability (PwD)</span>
            </label>
          </div>
          <h3>Set your NOEP password</h3>
          <div className="grid grid-2">
            <Field label="Password" hint="At least 10 characters with upper- and lower-case letters, a digit and a symbol">
              <input type="password" value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="new-password" required minLength={10} />
            </Field>
            <Field label="Confirm password" error={password2 && password !== password2 ? 'Passwords do not match' : undefined}>
              <input type="password" value={password2} onChange={(e) => setPassword2(e.target.value)} autoComplete="new-password" required />
            </Field>
          </div>
          <label className="check"><input type="checkbox" checked={confirm} onChange={(e) => setConfirm(e.target.checked)} /><span>I confirm that the profile details above are mine and correct.</span></label>
          <label className="check"><input type="checkbox" checked={terms} onChange={(e) => setTerms(e.target.checked)} /><span>I accept the platform terms and the privacy notice.</span></label>
          <label className="check"><input type="checkbox" checked={notify} onChange={(e) => setNotify(e.target.checked)} /><span>Send me SMS / e-mail updates about my registration and applications.</span></label>
          <button className="btn" disabled={busy || !confirm || !terms}>{busy ? 'Creating profile…' : 'Create profile and get my NEID'}</button>
        </form>
      )}

      {step === 4 && neid && (
        <div className="card" style={{ textAlign: 'center' }}>
          <h2>Registration complete</h2>
          <p>Welcome, <b>{neid.name}</b>. Your permanent National Examination ID is</p>
          <div className="neid">{neid.neid}</div>
          <p className="muted">Use this NEID for every examination. It never changes. A confirmation has been sent by SMS and e-mail.</p>
          <Link className="btn" to="/login">Log in now</Link>
        </div>
      )}
    </div>
  );
}
