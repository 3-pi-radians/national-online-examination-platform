import { useState } from 'react';
import { Link } from 'react-router-dom';
import { api } from '../../api';
import { Alert, Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { useStaff } from '../../staff';
import { useAction } from './common';

/* eslint-disable @typescript-eslint/no-explicit-any */
export function Ceremonies() {
  const { can } = useStaff();
  const list = useLoad(() => api.get<any[]>('/api/vault/key-ceremonies'));
  const [comment, setComment] = useState('');
  const a = useAction();
  if (list.loading) return <Spinner />;
  if (list.error) return <ErrorAlert error={list.error} />;
  const act = async (fn: () => Promise<any>, msg: string) => { const r = await a.run(fn, msg); if (r) list.reload(); };
  return (
    <>
      <h1>Key ceremonies</h1>
      <p className="muted">A release needs k of n custodian approvals, the scheduled time, and SA3's verified receipt of every bundle. Every attempt is recorded.</p>
      {a.feedback}
      {list.data!.length === 0 ? <Empty title="No key ceremonies" /> : list.data!.map((c) => (
        <div className="card" key={c.id}>
          <div className="card-head"><div><b>{c.paperTitle}</b> <span className="muted small">v{c.paperVersionNo} · {c.examCode} · <span className="mono">{c.ceremonyRef}</span></span>
            <div className="small muted">Release not before <b>{fmtDate(c.releaseNotBefore)}</b> · scheduled by {c.createdBy}</div></div>
            <div className="row"><Badge value={c.status} /><span className="badge badge-blue">{c.approvalsCount} / {c.threshold} of {c.custodianCount}</span></div></div>
          <div className="progress-bar" aria-label="Approvals"><div style={{ width: `${Math.min(100, (c.approvalsCount / c.threshold) * 100)}%` }} /></div>
          <div className="grid grid-2">
            <div>
              <h3>Custodians</h3>
              <ul className="timeline">{c.custodians.map((name: string) => {
                const ap = c.approvals.find((x: any) => x.custodian === name);
                return <li key={name}>{name} {ap ? <><Badge value={ap.decision} /> <span className="small muted">{fmtDate(ap.at)}</span>{ap.comment && <div className="small">{ap.comment}</div>}</> : <span className="small muted">awaiting</span>}</li>;
              })}</ul>
              {c.myTurn && <div className="moderation-box">
                <Alert kind="info">You hold share {c.custodians.length > 0 ? '' : ''}of this key. Approve only after verifying the paper reference, schedule and centres.</Alert>
                <Field label="Comment" hint="Required to decline"><input value={comment} onChange={(e) => setComment(e.target.value)} /></Field>
                <div className="row"><button className="btn btn-success" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/key-ceremonies/${c.id}/approvals`, { decision: 'APPROVE', comment }), 'Approval recorded')}>Approve release</button>
                  <button className="btn btn-danger" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/key-ceremonies/${c.id}/approvals`, { decision: 'DECLINE', comment }), 'Declined')}>Decline</button></div>
              </div>}
              {c.myDecision && <p className="small muted">Your decision: {c.myDecision}</p>}
              {c.attempts.length > 0 && <><h3>Release attempts</h3><ul className="timeline">{c.attempts.map((x: any, i: number) =>
                <li key={i}><Badge value={x.outcome} /> <span className="small muted">{x.actor} · {fmtDate(x.at)}</span><div className="small">{x.reason}</div></li>)}</ul></>}
            </div>
            <div>
              <h3>Bundles to SA3 ({c.bundles.length})</h3>
              <table><thead><tr><th>Centre / shift</th><th>Set</th><th>Status</th></tr></thead>
                <tbody>{c.bundles.map((b: any) => <tr key={b.bundleRef}><td>{b.centreCity} · {b.shiftCode}<div className="small muted mono">{b.bundleRef} · {b.ciphertextBytes} B</div></td>
                  <td>{b.setLabel}</td><td><Badge value={b.status} />{b.receiverRef && <div className="small muted">{b.receiverRef}</div>}</td></tr>)}</tbody></table>
              {can('RELEASE_MANAGE') && !['RELEASED', 'CANCELLED'].includes(c.status) && <div className="row" style={{ marginTop: '.75rem' }}>
                <button className="btn btn-secondary" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/key-ceremonies/${c.id}/dispatch`), 'Bundles sent to SA3')}>Dispatch bundles to SA3</button>
                <button className="btn" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/key-ceremonies/${c.id}/release`), 'Key released to SA3')}>Release key now</button>
                <button className="btn btn-danger" disabled={a.busy} onClick={() => { const r = prompt('Reason for cancelling (the key shares will be destroyed)'); if (r) act(() => api.post(`/api/vault/key-ceremonies/${c.id}/cancel`, { reason: r }), 'Ceremony cancelled'); }}>Cancel</button>
              </div>}
              {can('RELEASE_MANAGE') && <p className="small muted">Ceremonies that meet every condition are also released automatically at their time. <Link to={`/staff/papers`}>Papers →</Link></p>}
            </div>
          </div>
        </div>))}
    </>
  );
}
