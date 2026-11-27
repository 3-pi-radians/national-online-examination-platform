import { useState, type FormEvent } from 'react';
import { Link } from 'react-router-dom';
import { api, fileToBase64 } from '../../api';
import { Alert, ErrorAlert, Field, Spinner, useLoad } from '../../components/ui';
import { ROLE_LABEL } from '../../staff';

interface Reference { subjects: { code: string; name: string }[]; applicableRoles: string[]; languages: string[]; documentTypes: string[] }
interface Doc { docType: string; fileName: string; contentType: string; base64: string }

export function StaffApply() {
  const ref = useLoad(() => api.get<Reference>('/api/staff/reference'));
  const [f, setF] = useState({ fullName: '', email: '', phone: '', password: '', requestedRole: 'QUESTION_SETTER', qualifications: '',
    experienceYears: '0', experience: '', specialisation: '', certifications: '', institution: '' });
  const [expertise, setExpertise] = useState<string[]>([]);
  const [languages, setLanguages] = useState<string[]>(['English']);
  const [docs, setDocs] = useState<Doc[]>([]);
  const [docType, setDocType] = useState('DEGREE');
  const [agree, setAgree] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [done, setDone] = useState<{ staffCode: string; email: string } | null>(null);
  const set = (k: keyof typeof f, v: string) => setF({ ...f, [k]: v });
  const toggle = (list: string[], setList: (x: string[]) => void, v: string) => setList(list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);

  const addFile = async (file: File | undefined) => {
    if (!file) return;
    setDocs([...docs, { docType, fileName: file.name, contentType: file.type || 'application/octet-stream', base64: await fileToBase64(file) }]);
  };

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setBusy(true); setError(null);
    try {
      const r = await api.post<{ staffCode: string; email: string }>('/api/staff/applications', {
        ...f, experienceYears: Number(f.experienceYears), expertise, languages, documents: docs });
      setDone(r);
    } catch (err) { setError(err); } finally { setBusy(false); }
  };

  if (ref.loading) return <Spinner />;
  if (done) return (
    <div className="card" style={{ maxWidth: 640, margin: '1rem auto' }}>
      <h1>Application submitted</h1>
      <Alert kind="success" title={`Reference ${done.staffCode}`}>A confirmation e-mail has been recorded for {done.email} (simulated delivery).</Alert>
      <p>A system administrator will review your qualifications and documents. You can log in to follow the status, but you cannot access
        any examination material until your application is approved for a specific role and subject.</p>
      <Link className="btn" to="/staff/login">Go to staff login</Link>
    </div>
  );
  const r = ref.data!;
  return (
    <form className="card" onSubmit={submit} style={{ maxWidth: 900, margin: '0 auto' }}>
      <h1>Apply as examination staff</h1>
      <p className="muted">For subject experts who wish to set, moderate or translate questions, review papers or act as key custodians.
        Exam-body administrators are appointed by the system administrator.</p>
      <ErrorAlert error={error} />
      <h2>Personal details</h2>
      <div className="grid grid-3">
        <Field label="Full name"><input value={f.fullName} onChange={(e) => set('fullName', e.target.value)} required /></Field>
        <Field label="E-mail (login)"><input type="email" value={f.email} onChange={(e) => set('email', e.target.value)} required /></Field>
        <Field label="Mobile number"><input value={f.phone} onChange={(e) => set('phone', e.target.value.replace(/\D/g, ''))} maxLength={10} required /></Field>
        <Field label="Password" hint="10+ characters with upper and lower case, a digit and a symbol"><input type="password" value={f.password} onChange={(e) => set('password', e.target.value)} required autoComplete="new-password" /></Field>
        <Field label="Requested role"><select value={f.requestedRole} onChange={(e) => set('requestedRole', e.target.value)}>
          {r.applicableRoles.map((x) => <option key={x} value={x}>{ROLE_LABEL[x] ?? x}</option>)}</select></Field>
        <Field label="Current institution"><input value={f.institution} onChange={(e) => set('institution', e.target.value)} /></Field>
      </div>
      <h2>Qualifications and experience</h2>
      <Field label="Educational qualifications" hint="Degrees, institutions and years"><input value={f.qualifications} onChange={(e) => set('qualifications', e.target.value)} required /></Field>
      <div className="grid grid-3">
        <Field label="Years of experience"><input type="number" min={0} max={60} value={f.experienceYears} onChange={(e) => set('experienceYears', e.target.value)} /></Field>
        <Field label="Specialisation"><input value={f.specialisation} onChange={(e) => set('specialisation', e.target.value)} /></Field>
        <Field label="Certifications"><input value={f.certifications} onChange={(e) => set('certifications', e.target.value)} /></Field>
      </div>
      <Field label="Professional experience"><input value={f.experience} onChange={(e) => set('experience', e.target.value)} /></Field>
      <h3>Subject expertise</h3>
      <div className="chip-picker">{r.subjects.map((s) => (
        <button type="button" key={s.code} className={`chip ${expertise.includes(s.code) ? 'on' : ''}`} aria-pressed={expertise.includes(s.code)} onClick={() => toggle(expertise, setExpertise, s.code)}>{s.name}</button>))}</div>
      <h3>Languages known</h3>
      <div className="chip-picker">{r.languages.map((l) => (
        <button type="button" key={l} className={`chip ${languages.includes(l) ? 'on' : ''}`} aria-pressed={languages.includes(l)} onClick={() => toggle(languages, setLanguages, l)}>{l}</button>))}</div>
      <h2>Supporting documents</h2>
      <div className="row">
        <select value={docType} onChange={(e) => setDocType(e.target.value)} aria-label="Document type" style={{ width: 'auto' }}>
          {r.documentTypes.map((d) => <option key={d}>{d}</option>)}</select>
        <input type="file" accept=".pdf,.png,.jpg,.jpeg" aria-label="Upload document" style={{ width: 'auto' }} onChange={(e) => { addFile(e.target.files?.[0]); e.target.value = ''; }} />
      </div>
      <ul>{docs.map((d, i) => <li key={i} className="small">{d.docType}: {d.fileName} <button type="button" className="link" onClick={() => setDocs(docs.filter((_, j) => j !== i))}>remove</button></li>)}</ul>
      <p className="small muted">PDF, PNG or JPEG, up to 2 MB each. Documents are checked by a document-verification service (simulated in this environment).</p>
      <label className="check"><input type="checkbox" checked={agree} onChange={(e) => setAgree(e.target.checked)} />
        <span>I declare that the information is true and accept the confidentiality obligations of examination work.</span></label>
      <button className="btn" disabled={busy || !agree}>{busy ? 'Submitting…' : 'Submit application'}</button>
    </form>
  );
}
