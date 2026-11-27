import { Link } from 'react-router-dom';
import { api } from '../../api';
import { Badge, ErrorAlert, Spinner, fmtDate, useLoad } from '../../components/ui';
import { ROLE_LABEL, useStaff } from '../../staff';
import { csv } from './common';

export function StaffDashboard() {
  const { me, can } = useStaff();
  const profile = useLoad(() => api.get<any>('/api/staff/me'));
  if (profile.loading || !me) return <Spinner />;
  if (profile.error) return <ErrorAlert error={profile.error} />;
  const p = profile.data;
  const tiles: [string, string | number, string, string][] = [];
  if (can('QUESTION_AUTHOR')) {
    const q = me.myQuestions ?? {};
    tiles.push(['My questions', Object.values(q).reduce((a, b) => a + b, 0), `${q.DRAFT ?? 0} drafts · ${q.APPROVED ?? 0} approved · ${q.REJECTED ?? 0} returned`, '/staff/questions']);
  }
  if (me.moderationQueue) tiles.push(['Moderation queue', me.moderationQueue.questions + me.moderationQueue.translations, `${me.moderationQueue.questions} questions · ${me.moderationQueue.translations} translations`, '/staff/moderation']);
  if (can('TRANSLATION_AUTHOR')) tiles.push(['Translations', '→', `Languages: ${me.languages}`, '/staff/translations']);
  if (me.papers) tiles.push(['Question papers', Object.values(me.papers).reduce((a, b) => a + b, 0),
    Object.entries(me.papers).map(([k, v]) => `${v} ${k.toLowerCase().replace('_', ' ')}`).join(' · ') || 'none yet', '/staff/papers']);
  if (me.examsReceived !== undefined && can('EXAM_CONFIG_SYNC')) tiles.push(['Exams received from SA1', me.examsReceived, 'exam configuration', '/staff/exams']);
  if (can('CUSTODIAN_APPROVE')) tiles.push(['Ceremonies awaiting you', me.pendingCeremonies ?? 0, 'key-release approvals', '/staff/ceremonies']);
  return (
    <>
      <h1>Welcome, {p.fullName}</h1>
      <div className="card">
        <div className="row"><Badge value={p.status} /><span className="mono small">{p.staffCode}</span>
          {me.roles.map((r) => <span key={r} className="badge badge-blue">{ROLE_LABEL[r] ?? r}</span>)}</div>
        {p.status !== 'APPROVED' && <p className="muted">Your application is <b>{p.status.toLowerCase().replace('_', ' ')}</b>. You will be able to work on
          examination material once a system administrator approves it for a role and subject.</p>}
        <dl className="kv small">
          <dt>Authorised subjects</dt><dd>{csv(me.subjects)}</dd>
          <dt>Authorised exam bodies</dt><dd>{csv(me.examBodies)}</dd>
          <dt>Languages</dt><dd>{me.languages}</dd>
        </dl>
      </div>
      {tiles.length > 0 && <div className="grid grid-3">{tiles.map(([label, value, sub, to]) => (
        <Link to={to} className="card" key={label} style={{ textDecoration: 'none', color: 'inherit' }}>
          <div className="stat-label">{label}</div><div className="stat">{value}</div><div className="small muted">{sub}</div>
        </Link>))}</div>}
      <div className="grid grid-2">
        <div className="card"><h2>Application history</h2>
          <ul className="timeline">{p.decisions.map((d: any, i: number) => <li key={i}><Badge value={d.toStatus ?? d.action} label={d.action.replace('_', ' ')} /> <span className="small muted">{fmtDate(d.at)} · {d.actor}</span>{d.remarks && <div className="small">{d.remarks}</div>}</li>)}</ul></div>
        <div className="card"><h2>Messages</h2>
          <p className="small muted">E-mail and SMS are simulated: messages are recorded here instead of being sent.</p>
          {p.notifications.length === 0 ? <p className="muted">No messages.</p> :
            <ul className="timeline">{p.notifications.map((n: any, i: number) => <li key={i}><b>{n.subject ?? n.channel}</b> <span className="small muted">{fmtDate(n.at)} · {n.channel} · {n.status}</span><div className="small">{n.body}</div></li>)}</ul>}
        </div>
      </div>
    </>
  );
}
