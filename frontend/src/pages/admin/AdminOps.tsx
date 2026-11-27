import { useState } from 'react';
import { api } from '../../api';
import { useAuth } from '../../auth';
import { Alert, Badge, Empty, ErrorAlert, Spinner, fmtDate, rupees, useLoad } from '../../components/ui';
import type { AuditEvent, NotificationItem, Order } from '../../types';

interface Recon { runAt: string; ordersChecked: number; ordersUpdated: number; mismatches: string[]; ledgerNetPaise: number }

export function AdminPayments() {
  const { can } = useAuth();
  const { data, error, loading, reload } = useLoad(() => (can('PAYMENT_VIEW') ? api.get<Order[]>('/api/admin/payments') : Promise.resolve([])));
  const [recon, setRecon] = useState<Recon | null>(null);
  const [err, setErr] = useState<unknown>(null);
  const [msg, setMsg] = useState<string | null>(null);
  if (!can('PAYMENT_VIEW')) return <Alert kind="error">You do not have permission to view payments.</Alert>;
  const refund = async (o: Order) => {
    const reason = window.prompt(`Refund ${rupees(o.amountPaise)} for ${o.orderRef}? Enter the reason:`);
    if (!reason) return;
    setErr(null);
    try { await api.post(`/api/admin/payments/${o.orderRef}/refund`, { reason }); setMsg(`Refund processed for ${o.orderRef}`); reload(); } catch (e) { setErr(e); }
  };
  const reconcile = async () => {
    setErr(null);
    try { setRecon(await api.post<Recon>('/api/admin/payments/reconcile')); reload(); } catch (e) { setErr(e); }
  };
  return (
    <>
      <div className="card-head"><h1>Payment transactions</h1><button className="btn" onClick={reconcile}>Run reconciliation</button></div>
      {msg && <Alert kind="success" onClose={() => setMsg(null)}>{msg}</Alert>}
      <ErrorAlert error={error || err} />
      {recon && <Alert kind={recon.mismatches.length ? 'warning' : 'success'} title={`Reconciliation: ${recon.ordersChecked} orders checked, ${recon.ordersUpdated} updated, ${recon.mismatches.length} mismatches`}>
        Ledger net {rupees(recon.ledgerNetPaise)}{recon.mismatches.length > 0 && <ul>{recon.mismatches.map((m) => <li key={m}>{m}</li>)}</ul>}</Alert>}
      {loading ? <Spinner /> : (data ?? []).length === 0 ? <Empty title="No payments yet" /> : (
        <div className="card table-wrap"><table>
          <thead><tr><th>Order</th><th>Examination</th><th>Amount</th><th>Status</th><th>Transactions</th><th>Created</th><th /></tr></thead>
          <tbody>{data!.map((o) => (
            <tr key={o.orderRef}><td className="mono small">{o.orderRef}<div className="muted">{o.providerOrderId}</div></td><td className="small">{o.examName}<div className="muted">App #{o.applicationId} · attempt {o.attemptNo}</div></td>
              <td>{rupees(o.amountPaise)}</td><td><Badge value={o.status} /></td>
              <td className="small">{o.transactions.map((t) => <div key={t.providerPaymentId}>{t.status} · {t.method} · {t.source}{t.failureReason ? ` · ${t.failureReason}` : ''}</div>)}{o.receiptNumber && <div>Receipt {o.receiptNumber}</div>}</td>
              <td className="small">{fmtDate(o.createdAt)}</td>
              <td>{o.status === 'PAID' && can('PAYMENT_REFUND') && <button className="btn btn-sm btn-danger" onClick={() => refund(o)}>Refund</button>}</td></tr>))}</tbody>
        </table></div>
      )}
    </>
  );
}

export function AdminNotifications() {
  const { can } = useAuth();
  const { data, error, loading, reload } = useLoad(() => (can('NOTIFICATION_VIEW') ? api.get<NotificationItem[]>('/api/admin/notifications') : Promise.resolve([])));
  const [err, setErr] = useState<unknown>(null);
  if (!can('NOTIFICATION_VIEW')) return <Alert kind="error">You do not have permission to view notifications.</Alert>;
  const retry = async (n: NotificationItem) => { setErr(null); try { await api.post(`/api/admin/notifications/${n.id}/retry`); reload(); } catch (e) { setErr(e); } };
  return (
    <>
      <div className="card-head"><h1>Notifications</h1><button className="btn btn-sm btn-secondary" onClick={reload}>Refresh</button></div>
      <ErrorAlert error={error || err} />
      {loading ? <Spinner /> : (
        <div className="card table-wrap"><table>
          <thead><tr><th>When</th><th>Channel</th><th>Template</th><th>Recipient</th><th>Status</th><th>Attempts</th><th /></tr></thead>
          <tbody>{(data ?? []).map((n) => (
            <tr key={n.id}><td className="small">{fmtDate(n.createdAt)}</td><td>{n.channel}</td><td className="small">{n.templateCode}<div className="muted">{n.body.slice(0, 90)}…</div></td>
              <td className="small">{n.recipient}</td><td><Badge value={n.status} /></td><td>{n.attempts}</td>
              <td>{n.status !== 'SENT' && <button className="btn btn-sm btn-secondary" onClick={() => retry(n)}>Retry</button>}</td></tr>))}</tbody>
        </table></div>
      )}
    </>
  );
}

export function AdminAudit() {
  const { can } = useAuth();
  const { data, error, loading, reload } = useLoad(() => (can('AUDIT_VIEW') ? api.get<AuditEvent[]>('/api/admin/audit-events?limit=300') : Promise.resolve([])));
  const [verify, setVerify] = useState<{ valid: boolean; records: number; firstBrokenId?: number } | null>(null);
  const [q, setQ] = useState('');
  if (!can('AUDIT_VIEW')) return <Alert kind="error">You do not have permission to view the audit trail.</Alert>;
  const rows = (data ?? []).filter((e) => !q || `${e.action} ${e.actorId} ${e.entityType} ${e.entityId} ${e.details}`.toLowerCase().includes(q.toLowerCase()));
  return (
    <>
      <div className="card-head"><h1>Audit trail</h1>
        <div className="row"><input placeholder="Filter…" value={q} onChange={(e) => setQ(e.target.value)} style={{ width: 220 }} />
          <button className="btn btn-secondary btn-sm" onClick={reload}>Refresh</button>
          <button className="btn btn-sm" onClick={async () => setVerify(await api.get('/api/admin/audit-events/verify'))}>Verify hash chain</button></div></div>
      {verify && <Alert kind={verify.valid ? 'success' : 'error'} title={verify.valid ? `Hash chain intact (${verify.records} records)` : `Tampering detected at record #${verify.firstBrokenId}`} />}
      <ErrorAlert error={error} />
      {loading ? <Spinner /> : (
        <div className="card table-wrap"><table>
          <thead><tr><th>#</th><th>Time</th><th>Actor</th><th>Action</th><th>Entity</th><th>Details</th></tr></thead>
          <tbody>{rows.map((e) => (
            <tr key={e.id}><td>{e.id}</td><td className="small">{fmtDate(e.occurredAt)}</td><td className="small">{e.actorType}<div className="mono muted">{e.actorId}</div></td>
              <td><b className="small">{e.action}</b></td><td className="small">{e.entityType} {e.entityId}</td><td className="small">{e.details}<div className="mono muted" title={e.hash}>{e.hash.slice(0, 12)}…</div></td></tr>))}</tbody>
        </table></div>
      )}
    </>
  );
}
