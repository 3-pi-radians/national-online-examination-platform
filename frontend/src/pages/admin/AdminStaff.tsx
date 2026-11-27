import { useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { api, downloadFile } from '../../api';
import { Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { ROLE_LABEL } from '../../staff';
import { csv, useAction } from '../staff/common';

/* eslint-disable @typescript-eslint/no-explicit-any */
const STATUSES = ['APPLIED', 'UNDER_REVIEW', 'APPROVED', 'REJECTED', 'SUSPENDED', 'REVOKED'];

export function AdminStaff() {
  const [status, setStatus] = useState('');
  const [q, setQ] = useState('');
  const list = useLoad(() => api.get<any>(`/api/admin/staff?size=100${status ? `&status=${status}` : ''}${q ? `&q=${encodeURIComponent(q)}` : ''}`), [status, q]);
  return (
    <>
      <h1>Examination staff</h1>
      <p className="muted">Applications for question setters, moderators, translators, paper reviewers and key custodians. Nobody gets access to examination material until approved here for a role and a scope.</p>
      <div className="toolbar">
        <div className="segmented">{['', ...STATUSES].map((s) => <button key={s} className={status === s ? 'on' : ''} onClick={() => setStatus(s)}>{s ? s.replace('_', ' ').toLowerCase() : 'all'}</button>)}</div>
        <input className="search" type="search" placeholder="Search name, e-mail or code" aria-label="Search staff" value={q} onChange={(e) => setQ(e.target.value)} />
      </div>
      {list.loading ? <Spinner /> : list.error ? <ErrorAlert error={list.error} /> : list.data.items.length === 0 ? <Empty title="No staff" /> : (
        <div className="card table-wrap"><table><thead><tr><th>Name</th><th>Requested role</th><th>Active roles</th><th>Status</th><th>Applied</th></tr></thead>
          <tbody>{list.data.items.map((s: any) => <tr key={s.id}>
            <td><Link to={`/admin/staff/${s.id}`}><b>{s.fullName}</b></Link><div className="small muted">{s.email} · <span className="mono">{s.staffCode}</span></div></td>
            <td className="small">{ROLE_LABEL[s.requestedRole]}</td><td className="small">{s.activeRoles.map((r: string) => ROLE_LABEL[r] ?? r).join(', ') || '—'}</td>
            <td><Badge value={s.status} /></td><td className="small">{fmtDate(s.appliedAt)}</td></tr>)}</tbody></table></div>)}
    </>
  );
}

export function AdminStaffDetail() {
  const { id } = useParams();
  const ref = useLoad(() => api.get<any>('/api/staff/reference'));
  const [s, setS] = useState<any>(null);
  const [roles, setRoles] = useState<string[]>([]);
  const [subjects, setSubjects] = useState<string[]>([]);
  const [bodies, setBodies] = useState<string[]>([]);
  const [remarks, setRemarks] = useState('');
  const a = useAction();
  const apply = (d: any) => { setS(d); setRoles(d.roles.filter((r: any) => r.active).map((r: any) => r.role)); setSubjects(d.subjects); setBodies(d.examBodies); };
  useEffect(() => { api.get<any>(`/api/admin/staff/${id}`).then(apply).catch(a.setError); }, [id]);
  if (!s || ref.loading) return a.error ? <ErrorAlert error={a.error} /> : <Spinner />;
  const act = async (path: string, body: any, msg: string) => { const r = await a.run(() => api.post<any>(`/api/admin/staff/${id}/${path}`, body), msg); if (r) { apply(r); setRemarks(''); } };
  const access = { roles, subjects, examBodies: bodies, remarks };
  const toggle = (list: string[], set: (x: string[]) => void, v: string) => set(list.includes(v) ? list.filter((x) => x !== v) : [...list, v]);
  return (
    <>
      <Link to="/admin/staff" className="small">← Staff</Link>
      <div className="card-head"><div><h1>{s.fullName}</h1><div className="muted">{s.email} · {s.phone} · <span className="mono">{s.staffCode}</span></div></div><Badge value={s.status} /></div>
      {a.feedback}
      <div className="grid grid-2">
        <div className="card"><h2>Application</h2>
          <dl className="kv small">
            <dt>Requested role</dt><dd>{ROLE_LABEL[s.requestedRole]}</dd>
            <dt>Qualifications</dt><dd>{s.qualifications}</dd>
            <dt>Experience</dt><dd>{s.experienceYears} years. {s.experience}</dd>
            <dt>Expertise</dt><dd>{csv(s.expertise)}</dd>
            <dt>Specialisation</dt><dd>{s.specialisation ?? '—'}</dd>
            <dt>Languages</dt><dd>{csv(s.languages)}</dd>
            <dt>Certifications</dt><dd>{s.certifications ?? '—'}</dd>
            <dt>Institution</dt><dd>{s.institution ?? '—'}</dd>
          </dl>
          <h3>Documents</h3>
          <table><tbody>{s.documents.map((d: any) => <tr key={d.id}><td>{d.docType}</td><td><button className="link" onClick={() => downloadFile(`/api/admin/staff/${id}/documents/${d.id}`, d.fileName)}>{d.fileName}</button>
            <div className="small muted">{Math.round(d.sizeBytes / 102.4) / 10} KB · sha256 {d.sha256.slice(0, 12)}…</div></td><td><Badge value={d.verificationStatus} /><div className="small muted">{d.verificationRef}</div></td></tr>)}</tbody></table>
        </div>
        <div className="card"><h2>Decision</h2>
          <div className="field-label">Roles</div>
          <div className="chip-picker">{ref.data.allRoles.map((r: string) => <button type="button" key={r} className={`chip ${roles.includes(r) ? 'on' : ''}`} aria-pressed={roles.includes(r)} onClick={() => toggle(roles, setRoles, r)}>{ROLE_LABEL[r]}</button>)}</div>
          <div className="field-label">Authorised subjects (setters, moderators, translators)</div>
          <div className="chip-picker">{ref.data.subjects.map((x: any) => <button type="button" key={x.code} className={`chip ${subjects.includes(x.code) ? 'on' : ''}`} aria-pressed={subjects.includes(x.code)} onClick={() => toggle(subjects, setSubjects, x.code)}>{x.name}</button>)}</div>
          <div className="field-label">Authorised exam bodies (reviewers, custodians, exam-body administrators)</div>
          <div className="chip-picker">{ref.data.examBodies.map((b: string) => <button type="button" key={b} className={`chip ${bodies.includes(b) ? 'on' : ''}`} aria-pressed={bodies.includes(b)} onClick={() => toggle(bodies, setBodies, b)}>{b}</button>)}</div>
          <Field label="Remarks / reason" hint="Required to reject, suspend or revoke"><input value={remarks} onChange={(e) => setRemarks(e.target.value)} /></Field>
          <div className="row">
            {s.status === 'APPLIED' && <button className="btn" disabled={a.busy} onClick={() => act('review', { remarks }, 'Review started')}>Start review</button>}
            {s.status === 'UNDER_REVIEW' && <button className="btn btn-success" disabled={a.busy} onClick={() => act('approve', access, 'Approved')}>Approve with these roles</button>}
            {['APPLIED', 'UNDER_REVIEW'].includes(s.status) && <button className="btn btn-danger" disabled={a.busy} onClick={() => act('reject', { remarks }, 'Rejected')}>Reject</button>}
            {['APPROVED', 'SUSPENDED'].includes(s.status) && <button className="btn" disabled={a.busy} onClick={async () => { const r = await a.run(() => api.put<any>(`/api/admin/staff/${id}/access`, access), 'Roles and scopes updated'); if (r) apply(r); }}>Save roles and scopes</button>}
            {s.status === 'APPROVED' && <button className="btn btn-secondary" disabled={a.busy} onClick={() => act('suspend', { remarks }, 'Suspended – sessions ended')}>Suspend</button>}
            {s.status === 'SUSPENDED' && <button className="btn btn-secondary" disabled={a.busy} onClick={() => act('reinstate', { remarks }, 'Reinstated')}>Reinstate</button>}
            {['APPROVED', 'SUSPENDED'].includes(s.status) && <button className="btn btn-danger" disabled={a.busy} onClick={() => { if (confirm('Revoke permanently?')) act('revoke', { remarks }, 'Revoked'); }}>Revoke</button>}
          </div>
          <h3>Current access</h3>
          <table><tbody>{s.roles.map((r: any) => <tr key={r.role}><td>{ROLE_LABEL[r.role]}</td><td><Badge value={r.active ? 'ACTIVE' : 'REVOKED'} /></td><td className="small">{r.grantedBy} · {fmtDate(r.grantedAt)}</td></tr>)}</tbody></table>
          <p className="small">Permissions: {csv(s.permissions)}</p>
        </div>
      </div>
      <div className="card"><h2>Decision history</h2>
        <table><thead><tr><th>When</th><th>Action</th><th>Status</th><th>By</th><th>Remarks</th></tr></thead>
          <tbody>{s.decisions.map((d: any, i: number) => <tr key={i}><td className="small">{fmtDate(d.at)}</td><td>{d.action}</td><td className="small">{d.fromStatus ?? '—'} → {d.toStatus}</td><td className="small">{d.actor}</td><td className="small">{d.remarks}</td></tr>)}</tbody></table></div>
    </>
  );
}

export function AdminVault() {
  const o = useLoad(() => api.get<any>('/api/admin/vault/overview'));
  if (o.loading) return <Spinner />;
  if (o.error) return <ErrorAlert error={o.error} />;
  const d = o.data;
  const tile = (label: string, m: Record<string, number>) => <div className="card"><div className="stat-label">{label}</div>
    <div className="stat">{Object.values(m).reduce((a, b) => a + b, 0)}</div><div className="small muted">{Object.entries(m).map(([k, v]) => `${v} ${k.toLowerCase().replace('_', ' ')}`).join(' · ')}</div></div>;
  return (
    <>
      <h1>Paper vault oversight</h1>
      <p className="muted">Status only – the system administrator never sees question or answer content.</p>
      <div className="grid grid-3">{tile('Staff', d.staff)}{tile('Questions', d.questions)}{tile('Key ceremonies', d.ceremonies)}</div>
      <div className="card table-wrap"><h2>Papers</h2><table><thead><tr><th>Paper</th><th>Exam</th><th>Version</th><th>Status</th><th>Vault objects</th></tr></thead>
        <tbody>{d.papers.map((p: any) => <tr key={p.paperRef}><td>{p.title}<div className="small muted mono">{p.paperRef}</div></td><td>{p.examCode}</td><td>v{p.version}</td><td><Badge value={p.status} /></td><td>{p.vaultObjects}</td></tr>)}</tbody></table></div>
      <p className="small"><Link to="/admin/audit">Audit trail →</Link> (hash-chained; includes every staff, question, paper, key and release event)</p>
    </>
  );
}
