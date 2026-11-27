import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { api } from '../../api';
import { useAuth } from '../../auth';
import { Alert, Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, rupees, useLoad } from '../../components/ui';
import type { ApplicationDetail, ApplicationSummary } from '../../types';

const STATUSES = ['', 'DRAFT', 'DOCUMENTS_FETCHED', 'ELIGIBLE', 'NOT_ELIGIBLE', 'UNDER_REVIEW', 'SUBMITTED', 'CANCELLED'];

export function AdminApplications() {
  const [status, setStatus] = useState('');
  const { data, error, loading } = useLoad(() => api.get<ApplicationSummary[]>(`/api/admin/applications${status ? `?status=${status}` : ''}`), [status]);
  return (
    <>
      <div className="card-head"><h1>Applications</h1>
        <select value={status} onChange={(e) => setStatus(e.target.value)} style={{ width: 'auto' }}>{STATUSES.map((s) => <option key={s} value={s}>{s || 'All statuses'}</option>)}</select></div>
      <ErrorAlert error={error} />
      {loading ? <Spinner /> : (data ?? []).length === 0 ? <Empty title="No applications" /> : <AppTable rows={data!} />}
    </>
  );
}

function AppTable({ rows }: { rows: ApplicationSummary[] }) {
  return (
    <div className="card table-wrap"><table>
      <thead><tr><th>#</th><th>Examination</th><th>Status</th><th>Eligibility</th><th>Payment</th><th>Application no.</th><th>Updated</th><th /></tr></thead>
      <tbody>{rows.map((a) => (
        <tr key={a.id}><td>{a.id}</td><td>{a.examName}</td><td><Badge value={a.status} /></td><td><Badge value={a.eligibilityStatus} /></td><td><Badge value={a.paymentStatus} /></td>
          <td className="mono small">{a.applicationNumber ?? '—'}</td><td className="small">{fmtDate(a.submittedAt ?? a.createdAt)}</td>
          <td><Link className="btn btn-sm btn-secondary" to={`/admin/applications/${a.id}`}>Open</Link></td></tr>))}</tbody>
    </table></div>
  );
}

export function AdminReviews() {
  const { can } = useAuth();
  const { data, error, loading } = useLoad(() => (can('ELIGIBILITY_REVIEW') ? api.get<ApplicationSummary[]>('/api/admin/reviews') : Promise.resolve([])));
  if (!can('ELIGIBILITY_REVIEW')) return <Alert kind="error">You do not have permission to review eligibility.</Alert>;
  return (
    <>
      <h1>Manual eligibility review</h1>
      <p className="muted">Applications with missing or unverifiable information. Nothing here is approved automatically.</p>
      <ErrorAlert error={error} />
      {loading ? <Spinner /> : (data ?? []).length === 0 ? <Empty title="Nothing to review" /> : <AppTable rows={data!} />}
    </>
  );
}

export function AdminApplicationDetail() {
  const { id } = useParams();
  const { can } = useAuth();
  const { data: a, setData, error, loading } = useLoad(() => api.get<ApplicationDetail>(`/api/admin/applications/${id}`), [id]);
  const [note, setNote] = useState('');
  const [err, setErr] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  if (loading) return <Spinner />;
  if (error || !a) return <ErrorAlert error={error} />;
  const review = async (decision: 'APPROVE' | 'REJECT') => {
    setBusy(true); setErr(null);
    try { setData(await api.post<ApplicationDetail>(`/api/admin/applications/${a.id}/review`, { decision, note })); setNote(''); }
    catch (e) { setErr(e); } finally { setBusy(false); }
  };
  return (
    <>
      <Link to="/admin/applications" className="small">← Applications</Link>
      <div className="card-head"><div><h1>{a.candidateName}</h1><div className="muted">NEID <span className="mono">{a.neid}</span> · {a.exam.name}</div></div>
        <div className="row"><Badge value={a.status} /><Badge value={a.paymentStatus} /></div></div>
      <ErrorAlert error={err} />
      <div className="grid grid-2">
        <div className="card">
          <h2>Application</h2>
          <dl className="kv">
            <dt>Application no.</dt><dd className="mono">{a.applicationNumber ?? '—'}</dd>
            <dt>Declared qualification</dt><dd>{a.declaredQualification}</dd>
            <dt>Language</dt><dd>{a.examLanguage}</dd>
            {a.papers?.selected.length > 0 && <><dt>Papers</dt><dd>{a.papers.selected.map((p) => p.code).join(', ')}</dd></>}
            <dt>Cities</dt><dd>{a.cityPreferences.map((p) => `${p.priority}. ${p.cityName}`).join(', ') || '—'}</dd>
            <dt>Fee</dt><dd>{a.fee ? `${rupees(a.fee.finalFeePaise)}${a.fee.appliedRule ? ` (${a.fee.appliedRule})` : ''}` : '—'}</dd>
            <dt>Submitted</dt><dd>{fmtDate(a.submittedAt)}</dd>
          </dl>
          <h3>Documents</h3>
          <table><tbody>{a.requiredDocuments.map((d) => <tr key={d.docType}><td>{d.label}</td><td>{d.mandatory ? 'mandatory' : 'if applicable'}</td><td><Badge value={d.status} /></td></tr>)}</tbody></table>
        </div>
        <div className="card">
          <h2>Eligibility {a.eligibility && <Badge value={a.eligibility.outcome} />}</h2>
          {a.eligibility ? <>
            <div className="small muted">Rule version {a.eligibility.ruleVersionNo} · {fmtDate(a.eligibility.evaluatedAt)}</div>
            {a.eligibility.results.map((r, i) => <div className="result-row" key={i}><div><Badge value={r.outcome} /></div><div className="small"><b>{r.description}</b><div>{r.detail}</div></div></div>)}
            {a.eligibility.reviewStatus && <p>Review: <Badge value={a.eligibility.reviewStatus} /> {a.eligibility.reviewNote}</p>}
            {a.eligibility.reviewStatus === 'PENDING' && can('ELIGIBILITY_REVIEW') && <>
              <Field label="Review note (required)"><input value={note} onChange={(e) => setNote(e.target.value)} placeholder="e.g. marksheet verified with the board" /></Field>
              <div className="row"><button className="btn btn-success" disabled={busy || !note.trim()} onClick={() => review('APPROVE')}>Approve as eligible</button>
                <button className="btn btn-danger" disabled={busy || !note.trim()} onClick={() => review('REJECT')}>Reject</button></div>
            </>}
          </> : <p className="muted">Not evaluated yet.</p>}
        </div>
      </div>
      {a.payments.length > 0 && <div className="card"><h2>Payments</h2><table><tbody>{a.payments.map((o) => (
        <tr key={o.orderRef}><td className="mono small">{o.orderRef}</td><td>{rupees(o.amountPaise)}</td><td><Badge value={o.status} /></td><td className="small">{o.receiptNumber ?? o.failureReason}</td></tr>))}</tbody></table></div>}
    </>
  );
}
