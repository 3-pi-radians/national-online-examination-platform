import { Link } from 'react-router-dom';
import { api } from '../../api';
import { useAuth } from '../../auth';
import { Spinner, useLoad } from '../../components/ui';
import type { ApplicationSummary, Exam, Order } from '../../types';

export function AdminHome() {
  const { session, can } = useAuth();
  const apps = useLoad(() => (can('APPLICATION_VIEW') ? api.get<ApplicationSummary[]>('/api/admin/applications') : Promise.resolve([])));
  const exams = useLoad(() => (can('EXAM_MANAGE') ? api.get<Exam[]>('/api/admin/exams') : Promise.resolve([])));
  const pays = useLoad(() => (can('PAYMENT_VIEW') ? api.get<Order[]>('/api/admin/payments') : Promise.resolve([])));
  if (apps.loading || exams.loading || pays.loading) return <Spinner />;
  const a = apps.data ?? [];
  const tiles: [string, string | number, string, string?][] = [];
  if (can('EXAM_MANAGE')) tiles.push(['Published examinations', (exams.data ?? []).filter((e) => e.published).length, `${(exams.data ?? []).length} configured`, '/admin/exams']);
  if (can('APPLICATION_VIEW')) {
    tiles.push(['Applications', a.length, `${a.filter((x) => x.status === 'SUBMITTED').length} submitted`, '/admin/applications']);
    tiles.push(['Awaiting manual review', a.filter((x) => x.status === 'UNDER_REVIEW').length, 'eligibility reviews', '/admin/reviews']);
  }
  if (can('PAYMENT_VIEW')) {
    const paid = (pays.data ?? []).filter((o) => o.status === 'PAID');
    tiles.push(['Fees collected', '₹' + (paid.reduce((s, o) => s + o.amountPaise, 0) / 100).toLocaleString('en-IN'), `${paid.length} paid orders`, '/admin/payments']);
  }
  if (can('CBT_INVIGILATE')) tiles.push(['Centre operations', '→', 'gate check-in and live sessions', '/admin/centre-ops']);
  if (can('CBT_MANAGE')) tiles.push(['Exam delivery', '→', 'edge servers, papers, uploads', '/admin/delivery']);
  if (['EVAL_MANAGE', 'EVAL_MARK', 'EVAL_MODERATE', 'CHALLENGE_REVIEW', 'GRIEVANCE_HANDLE', 'RESULT_PUBLISH', 'RESULT_VIEW'].some(can)) tiles.push(['Evaluation and results', '→', 'marking, answer keys, results, grievances', '/admin/evaluation']);
  return (
    <>
      <h1>Administration</h1>
      <p className="muted">Signed in as {session?.name}. Permissions: {session?.permissions.join(', ')}</p>
      <div className="grid grid-3">{tiles.map(([label, value, sub, to]) => (
        <Link to={to ?? '#'} className="card" key={label} style={{ textDecoration: 'none', color: 'inherit' }}>
          <div className="stat-label">{label}</div><div className="stat">{value}</div><div className="small muted">{sub}</div>
        </Link>))}</div>
    </>
  );
}
