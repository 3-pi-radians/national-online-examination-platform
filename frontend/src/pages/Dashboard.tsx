import { useState } from 'react';
import { MyCentres } from './AdmitCards';
import { Link } from 'react-router-dom';
import { api } from '../api';
import { useAuth } from '../auth';
import { Badge, ErrorAlert, Spinner, fmtDate, useLoad } from '../components/ui';
import { ExamCard } from '../components/ExamCard';
import type { ApplicationSummary, Exam, Profile } from '../types';

export const NEXT_STEP: Record<string, string> = {
  FETCH_DOCUMENTS: 'Retrieve documents from DigiLocker', CHECK_ELIGIBILITY: 'Check eligibility', AWAIT_REVIEW: 'Awaiting officer review',
  SELECT_CITIES: 'Choose examination cities', REVIEW_FEE: 'Review fee', PAY: 'Pay the fee', CONFIRM_WAIVER: 'Confirm fee waiver',
  SUBMIT: 'Submit application', DONE: 'Submitted', NONE: 'No further action',
};

// Progress of an application through the wizard: Documents → Eligibility → Cities → Fee → Payment → Submitted
const PROGRESS = ['Documents', 'Eligibility', 'Cities', 'Fee', 'Payment', 'Submitted'];
const PROGRESS_OF: Record<string, number> = {
  FETCH_DOCUMENTS: 0, CHECK_ELIGIBILITY: 1, AWAIT_REVIEW: 1, NONE: 1, SELECT_CITIES: 2, REVIEW_FEE: 3, PAY: 4, CONFIRM_WAIVER: 4, SUBMIT: 5, DONE: 6,
};
const CATEGORY: Record<string, string> = { GEN: 'General', OBC: 'OBC', SC: 'SC', ST: 'ST', EWS: 'EWS' };

function greeting() {
  const h = new Date().getHours();
  return h < 12 ? 'Good morning' : h < 17 ? 'Good afternoon' : 'Good evening';
}

function CopyNeid({ neid }: { neid: string }) {
  const [copied, setCopied] = useState(false);
  return (
    <button type="button" className="neid-copy" aria-label="Copy NEID" onClick={() => {
      navigator.clipboard?.writeText(neid).then(() => { setCopied(true); setTimeout(() => setCopied(false), 1500); }).catch(() => {});
    }}>{copied ? '✓ Copied' : 'Copy'}</button>
  );
}

function AppCard({ a }: { a: ApplicationSummary }) {
  const step = PROGRESS_OF[a.nextStep] ?? 0;
  const finished = a.nextStep === 'DONE';
  const blocked = a.nextStep === 'NONE' || a.status === 'NOT_ELIGIBLE' || a.status === 'CANCELLED';
  const waiting = a.nextStep === 'AWAIT_REVIEW';
  return (
    <article className={`card app-card ${finished ? 'app-done' : blocked ? 'app-blocked' : ''}`}>
      <div className="app-card-top">
        <div>
          <div className="exam-body">{a.examBodyName}</div>
          <h3>{a.examName}</h3>
        </div>
        <Badge value={a.status} />
      </div>
      {!finished && <ol className="progress" aria-label="Application progress">
        {PROGRESS.map((p, i) => (
          <li key={p} className={i < step || finished ? 'done' : i === step && !blocked ? 'current' : ''}><span>{p}</span></li>
        ))}
      </ol>}
      <div className="app-card-foot">
        <div className="small">
          {finished ? <>Application no. <b className="mono">{a.applicationNumber}</b>{a.submittedAt && <span className="muted"> · {fmtDate(a.submittedAt, false)}</span>}</>
            : blocked ? <span className="muted">{a.status === 'NOT_ELIGIBLE' ? 'Not eligible for this examination' : 'No further action'}</span>
            : <>Next: <b>{NEXT_STEP[a.nextStep] ?? a.nextStep}</b>{waiting && <span className="muted"> · we will notify you</span>}</>}
        </div>
        <div className="row">
          {finished && <Link className="btn btn-sm btn-secondary" to={`/applications/${a.id}/receipt`}>Receipt</Link>}
          <Link className={`btn btn-sm ${finished || blocked || waiting ? 'btn-secondary' : ''}`} to={`/applications/${a.id}`}>{finished || blocked || waiting ? 'View' : 'Continue →'}</Link>
        </div>
      </div>
    </article>
  );
}

export function Dashboard() {
  const { session } = useAuth();
  const profile = useLoad(() => api.get<Profile>('/api/candidates/me'));
  const apps = useLoad(() => api.get<ApplicationSummary[]>('/api/applications'));
  const exams = useLoad(() => api.get<Exam[]>('/api/exams'));
  if (profile.loading || apps.loading) return <Spinner />;
  const error = profile.error || apps.error;
  if (error) return <ErrorAlert error={error} />;
  const p = profile.data!;
  const list = apps.data ?? [];
  const submitted = list.filter((a) => a.nextStep === 'DONE').length;
  const actionNeeded = list.filter((a) => !['DONE', 'NONE', 'AWAIT_REVIEW'].includes(a.nextStep) && a.status !== 'CANCELLED').length;
  const underReview = list.filter((a) => a.nextStep === 'AWAIT_REVIEW').length;
  const open = (exams.data ?? []).filter((e) => e.applicationOpen && !list.some((a) => a.examId === e.id && a.status !== 'CANCELLED'));
  const neid = session?.neid ?? p.neid;
  // In-progress applications first, then the most recent; the full list lives on "My applications".
  const rank = (a: ApplicationSummary) => (a.nextStep === 'DONE' || a.nextStep === 'NONE' || a.status === 'CANCELLED' ? 1 : 0);
  const shown = [...list].sort((x, y) => rank(x) - rank(y) || y.createdAt.localeCompare(x.createdAt)).slice(0, 4);
  return (
    <>
      <section className="dash-hero">
        <div className="dash-hero-main">
          <div className="dash-greet">{greeting()},</div>
          <h1>{p.fullName}</h1>
          <div className="dash-tags">
            <span className="dash-tag">✓ Identity verified · {p.maskedIdentityRef}</span>
            <span className="dash-tag">Category: {CATEGORY[p.category] ?? p.category}{p.pwd ? ' · PwD' : ''}</span>
            <span className="dash-tag">Profile via {p.profileSource === 'DIGILOCKER' ? 'DigiLocker' : p.profileSource}</span>
          </div>
        </div>
        <div className="neid-box">
          <div className="neid-label">National Examination ID</div>
          <div className="neid-value mono">{neid}</div>
          <div className="neid-foot"><span>Permanent · use for every application</span><CopyNeid neid={neid} /></div>
        </div>
      </section>

      <div className="stat-row">
        <div className="stat-tile"><span className="stat-num">{list.length}</span><span className="stat-txt">Applications</span></div>
        <div className="stat-tile tone-amber"><span className="stat-num">{actionNeeded}</span><span className="stat-txt">Need your action</span></div>
        <div className="stat-tile tone-blue"><span className="stat-num">{underReview}</span><span className="stat-txt">Under review</span></div>
        <div className="stat-tile tone-green"><span className="stat-num">{submitted}</span><span className="stat-txt">Submitted</span></div>
      </div>

      <MyCentres />

      <div className="section-head">
        <h2>My applications</h2>
        {list.length > 0 && <Link className="small" to="/applications">{list.length > shown.length ? `See all ${list.length} →` : 'See all →'}</Link>}
      </div>
      {list.length === 0 ? (
        <div className="empty empty-cta">
          <div className="empty-icon" aria-hidden>📝</div>
          <div className="empty-title">You have not applied to any examination yet</div>
          <p className="muted small">Your identity is already verified, so applying takes a few minutes: fetch documents from DigiLocker, check eligibility, pick cities and pay.</p>
          <Link className="btn" to="/exams">Browse open examinations</Link>
        </div>
      ) : (
        <div className="app-list">{shown.map((a) => <AppCard key={a.id} a={a} />)}</div>
      )}

      {open.length > 0 && <>
        <div className="section-head">
          <h2>Open for applications</h2>
          <Link className="small" to="/exams">All examinations →</Link>
        </div>
        <div className="exam-grid">{open.map((e) => <ExamCard key={e.id} e={e} />)}</div>
      </>}

      <div className="quick-links">
        <Link to="/profile" className="quick"><span aria-hidden>👤</span><b>My profile</b><small>Verified details & consents</small></Link>
        <Link to="/documents" className="quick"><span aria-hidden>📄</span><b>Documents</b><small>Fetched from DigiLocker</small></Link>
        <Link to="/payments" className="quick"><span aria-hidden>💳</span><b>Payments</b><small>Receipts & refunds</small></Link>
        <Link to="/notifications" className="quick"><span aria-hidden>🔔</span><b>Notifications</b><small>SMS & e-mail history</small></Link>
      </div>
    </>
  );
}
