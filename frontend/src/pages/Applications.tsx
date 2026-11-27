import { Link } from 'react-router-dom';
import { api } from '../api';
import { Badge, Empty, ErrorAlert, Spinner, fmtDate, useLoad } from '../components/ui';
import type { ApplicationSummary } from '../types';
import { NEXT_STEP } from './Dashboard';

export function Applications() {
  const { data, error, loading, reload } = useLoad(() => api.get<ApplicationSummary[]>('/api/applications'));
  if (loading) return <Spinner />;
  if (error) return <ErrorAlert error={error} onRetry={reload} />;
  return (
    <>
      <h1>My applications</h1>
      {(data ?? []).length === 0 ? <Empty title="No applications yet"><Link to="/exams">Browse examinations</Link></Empty> : (
        <div className="grid grid-2">{data!.map((a) => (
          <div className="card" key={a.id}>
            <div className="row"><Badge value={a.status} /><Badge value={a.paymentStatus} /><span className="spacer" /><span className="small muted">Started {fmtDate(a.createdAt, false)}</span></div>
            <h3>{a.examName}</h3>
            <div className="small muted">{a.examBodyName}</div>
            <dl className="kv small" style={{ marginTop: '.5rem' }}>
              <dt>Application no.</dt><dd className="mono">{a.applicationNumber ?? 'Assigned on submission'}</dd>
              <dt>Eligibility</dt><dd>{a.eligibilityStatus ? <Badge value={a.eligibilityStatus} /> : '—'}</dd>
              <dt>Next step</dt><dd>{NEXT_STEP[a.nextStep]}</dd>
            </dl>
            <div className="row" style={{ marginTop: '.75rem' }}>
              <Link className="btn btn-sm" to={`/applications/${a.id}`}>Open</Link>
              {a.status === 'SUBMITTED' && <Link className="btn btn-sm btn-secondary" to={`/applications/${a.id}/receipt`}>Confirmation</Link>}
            </div>
          </div>
        ))}</div>
      )}
    </>
  );
}
