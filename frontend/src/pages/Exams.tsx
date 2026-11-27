import { useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, ApiError } from '../api';
import { useAuth } from '../auth';
import { Alert, Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, rupees, useLoad } from '../components/ui';
import type { ApplicationDetail, Exam } from '../types';
import { ExamCard, QUAL } from '../components/ExamCard';


export function Exams() {
  const { data, error, loading, reload } = useLoad(() => api.get<Exam[]>('/api/exams'));
  const [filter, setFilter] = useState<'open' | 'all'>('open');
  const [query, setQuery] = useState('');
  if (loading) return <Spinner />;
  if (error) return <ErrorAlert error={error} onRetry={reload} />;
  const all = data ?? [];
  const openCount = all.filter((e) => e.applicationOpen).length;
  const q = query.trim().toLowerCase();
  const list = all
    .filter((e) => filter === 'all' || e.applicationOpen)
    .filter((e) => !q || [e.name, e.code, e.examBodyName, e.eligibilitySummary ?? ''].some((v) => v.toLowerCase().includes(q)))
    .sort((a, b) => Number(b.applicationOpen) - Number(a.applicationOpen) || a.applicationCloseAt.localeCompare(b.applicationCloseAt));
  return (
    <>
      <div className="page-head">
        <div>
          <h1>Examinations</h1>
          <p className="muted">Published examinations from authorised examination bodies. Register once, then apply to any of them with your NEID.</p>
        </div>
      </div>
      <div className="toolbar">
        <div className="segmented" role="tablist" aria-label="Filter examinations">
          <button role="tab" aria-selected={filter === 'open'} className={filter === 'open' ? 'on' : ''} onClick={() => setFilter('open')}>Applications open <span className="count">{openCount}</span></button>
          <button role="tab" aria-selected={filter === 'all'} className={filter === 'all' ? 'on' : ''} onClick={() => setFilter('all')}>All published <span className="count">{all.length}</span></button>
        </div>
        <input className="search" type="search" placeholder="Search by name, code or exam body" aria-label="Search examinations" value={query} onChange={(e) => setQuery(e.target.value)} />
      </div>
      {list.length === 0 && <Empty title="No examinations to show">{q ? 'Try a different search.' : 'Try “All published”.'}</Empty>}
      <div className="exam-grid">
        {list.map((e) => <ExamCard key={e.id} e={e} />)}
      </div>
    </>
  );
}

export function ExamDetail() {
  const { code } = useParams();
  const { session } = useAuth();
  const navigate = useNavigate();
  const { data: e, error, loading } = useLoad(() => api.get<Exam>(`/api/exams/${code}`), [code]);
  const [language, setLanguage] = useState('');
  const [qualification, setQualification] = useState('');
  const [busy, setBusy] = useState(false);
  const [applyError, setApplyError] = useState<unknown>(null);

  if (loading) return <Spinner />;
  if (error || !e) return <ErrorAlert error={error} />;

  const apply = async (ev: FormEvent) => {
    ev.preventDefault();
    setBusy(true);
    setApplyError(null);
    try {
      const a = await api.post<ApplicationDetail>('/api/applications', { examId: e.id, examLanguage: language, declaredQualification: qualification });
      navigate(`/applications/${a.id}`);
    } catch (err) {
      if (err instanceof ApiError && err.code === 'DUPLICATE_APPLICATION' && err.details?.applicationId) {
        navigate(`/applications/${err.details.applicationId}`);
        return;
      }
      setApplyError(err);
    } finally {
      setBusy(false);
    }
  };

  return (
    <>
      <Link to="/exams" className="small">← All examinations</Link>
      <div className="card">
        <div className="row"><Badge value={e.applicationOpen ? 'OPEN' : 'CLOSED'} label={e.applicationOpen ? 'Applications open' : 'Applications closed'} /><span className="muted">{e.examBodyName}</span></div>
        <h1>{e.name}</h1>
        <p>{e.description}</p>
        <dl className="kv">
          <dt>Application window</dt><dd>{fmtDate(e.applicationOpenAt)} – {fmtDate(e.applicationCloseAt)}</dd>
          <dt>Eligibility</dt><dd>{e.eligibilitySummary}</dd>
          <dt>Minimum qualification</dt><dd>{QUAL[e.requiredQualification]}</dd>
          <dt>Examination fee</dt><dd>{rupees(e.baseFeePaise)}{e.feeRules.length > 0 && <ul className="small">{e.feeRules.map((f) => <li key={f.ruleCode}>{f.description}: {f.adjustmentType === 'WAIVE' ? 'no fee' : f.adjustmentType === 'FIXED_FEE' ? rupees(f.adjustmentValue) : `${f.adjustmentValue}% off`}</li>)}</ul>}</dd>
          {e.maxPapers > 0 && e.papers.length > 0 && <><dt>Papers / subjects</dt><dd>Choose {e.maxPapers === 1 ? 'one' : `up to ${e.maxPapers}`}{e.feePerPaper && e.maxPapers > 1 ? ' (fee per paper)' : ''}:<div className="paper-list">{e.papers.map((p) => <span key={p.code} className="paper-chip"><b className="mono">{p.code}</b> {p.name}</span>)}</div></dd></>}
          <dt>Languages</dt><dd>{e.languages.join(', ')}</dd>
          <dt>Examination cities</dt><dd>{e.cities.map((c) => c.cityName).join(', ')}</dd>
          <dt>Documents (DigiLocker)</dt><dd>{e.requiredDocuments.map((d) => `${d.label}${d.mandatory ? '' : ' (if applicable)'}`).join('; ')}</dd>
          <dt>Instructions</dt><dd>{e.instructions ?? '—'}</dd>
          <dt>Eligibility rules</dt><dd>Version {e.activeRuleVersion ?? '—'} (evaluated automatically)</dd>
        </dl>
      </div>
      {e.applicationOpen && (
        <div className="card">
          <h2>Apply</h2>
          {!session && <Alert kind="info">Please <Link to="/login" state={{ from: `/exams/${e.code}` }}>log in</Link> with your NEID to apply. New here? <Link to="/register">Register once</Link>.</Alert>}
          {session?.role === 'CANDIDATE' && (
            <form onSubmit={apply}>
              <p className="muted small">Your application will be linked to your NEID <b className="mono">{session.neid}</b>.</p>
              <ErrorAlert error={applyError} />
              <div className="grid grid-2">
                <Field label="Examination language">
                  <select value={language} onChange={(x) => setLanguage(x.target.value)} required>
                    <option value="">Select…</option>{e.languages.map((l) => <option key={l}>{l}</option>)}
                  </select>
                </Field>
                <Field label="Your highest qualification" hint="Verified against your DigiLocker documents">
                  <select value={qualification} onChange={(x) => setQualification(x.target.value)} required>
                    <option value="">Select…</option>{Object.entries(QUAL).map(([k, v]) => <option key={k} value={k}>{v}</option>)}
                  </select>
                </Field>
              </div>
              <button className="btn" disabled={busy}>{busy ? 'Starting…' : 'Start application'}</button>
            </form>
          )}
        </div>
      )}
    </>
  );
}
