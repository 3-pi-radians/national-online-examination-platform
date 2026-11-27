import { api } from '../../api';
import { Badge, Empty, ErrorAlert, Spinner, fmtDate, useLoad } from '../../components/ui';
import { useAction } from './common';

/* eslint-disable @typescript-eslint/no-explicit-any */
export function StaffExams() {
  const list = useLoad(() => api.get<any[]>('/api/vault/exams'));
  const a = useAction();
  const sync = async () => { const r = await a.run(() => api.post<any[]>('/api/vault/exams/sync'), undefined);
    if (r) { a.setMsg(r.map((x) => `${x.examCode}: ${x.outcome}`).join(' · ')); list.reload(); } };
  if (list.loading) return <Spinner />;
  return (
    <>
      <div className="card-head"><div><h1>Exam configuration from SA1</h1>
        <p className="muted">SA1 (exam administration) is the source of truth. SA2 receives it through the contract <span className="mono">sa1.exam-configuration.v1</span> and keeps a validated snapshot – it never reads SA1's database.</p></div>
        <button className="btn" disabled={a.busy} onClick={sync}>{a.busy ? 'Receiving…' : 'Receive latest from SA1'}</button></div>
      {a.feedback}
      <ErrorAlert error={list.error} />
      {(list.data ?? []).length === 0 ? <Empty title="No exam configuration received yet" /> :
        <div className="grid grid-2">{list.data!.map((e) => (
          <div className="card" key={e.examCode}>
            <div className="card-head"><div><b>{e.examName}</b><div className="small muted mono">{e.examCode} · {e.examBodyCode}</div></div>
              <Badge value={e.configuration.published ? 'OPEN' : 'DRAFT'} label={e.configuration.published ? 'Published in SA1' : 'Not published'} /></div>
            <dl className="kv small">
              <dt>Papers / subjects</dt><dd>{e.configuration.papers.map((p: any) => p.code).join(', ')}</dd>
              <dt>Shifts</dt><dd>{e.configuration.shifts.length === 0 ? '—' : e.configuration.shifts.map((s: any) => <div key={s.code}>{s.code} {s.stage}: {fmtDate(s.startsAt)} ({s.durationMinutes} min)</div>)}</dd>
              <dt>Centres (cities)</dt><dd>{e.configuration.cities.join(', ')}</dd>
              <dt>Received</dt><dd>{fmtDate(e.syncedAt)} by {e.syncedBy} · <span className="mono">{e.configHash.slice(0, 12)}…</span></dd>
            </dl>
          </div>))}</div>}
    </>
  );
}
