import { Link } from 'react-router-dom';
import { api } from '../api';
import { Badge, Empty, ErrorAlert, Spinner, fmtDate, rupees, useLoad } from '../components/ui';
import type { Consent, DocumentView, NotificationItem, Order, Profile } from '../types';

export function Documents() {
  const { data, error, loading } = useLoad(() => api.get<DocumentView[]>('/api/candidates/me/documents'));
  if (loading) return <Spinner />;
  if (error) return <ErrorAlert error={error} />;
  return (
    <>
      <h1>Education documents</h1>
      <p className="muted">References to documents retrieved from DigiLocker with your consent. The documents themselves are not stored by NOEP.</p>
      {(data ?? []).length === 0 ? <Empty title="No documents yet">Documents are fetched when you apply for an examination.</Empty> : (
        <div className="card table-wrap"><table>
          <thead><tr><th>Document</th><th>Issuing authority</th><th>Year</th><th>Marks</th><th>Status</th><th>Retrieved</th></tr></thead>
          <tbody>{data!.map((d) => (
            <tr key={d.id}><td><b>{d.docLabel}</b><div className="small muted">{d.qualification}</div><div className="mono small muted">{d.documentRef}</div></td>
              <td>{d.issuer}</td><td>{d.passingYear ?? '—'}</td><td>{d.percentage != null ? `${d.percentage}%` : '—'}</td>
              <td><Badge value={d.verificationStatus} />{!d.nameMatchesProfile && <div><Badge value="UNVERIFIABLE" label="Name mismatch" /></div>}</td>
              <td className="small">{fmtDate(d.fetchedAt)}</td></tr>))}</tbody>
        </table></div>
      )}
    </>
  );
}

export function Payments() {
  const { data, error, loading } = useLoad(() => api.get<Order[]>('/api/candidates/me/payments'));
  if (loading) return <Spinner />;
  if (error) return <ErrorAlert error={error} />;
  return (
    <>
      <h1>Payment history</h1>
      {(data ?? []).length === 0 ? <Empty title="No payments yet" /> : (
        <div className="card table-wrap"><table>
          <thead><tr><th>Examination</th><th>Order</th><th>Amount</th><th>Status</th><th>Details</th><th>Date</th><th /></tr></thead>
          <tbody>{data!.map((o) => (
            <tr key={o.orderRef}><td>{o.examName}<div className="small muted">Attempt #{o.attemptNo}</div></td><td className="mono small">{o.orderRef}</td>
              <td>{rupees(o.amountPaise)}</td><td><Badge value={o.status} /></td>
              <td className="small">{o.failureReason ?? (o.receiptNumber ? `Receipt ${o.receiptNumber}` : '')}</td>
              <td className="small">{fmtDate(o.paidAt ?? o.createdAt)}</td>
              <td>{o.receiptNumber ? <Link className="btn btn-sm btn-secondary" to={`/payments/${o.orderRef}/receipt`}>Receipt</Link>
                : <Link className="btn btn-sm btn-secondary" to={`/applications/${o.applicationId}`}>Application</Link>}</td></tr>))}</tbody>
        </table></div>
      )}
    </>
  );
}

export function Notifications() {
  const { data, error, loading, reload } = useLoad(() => api.get<NotificationItem[]>('/api/candidates/me/notifications'));
  if (loading) return <Spinner />;
  if (error) return <ErrorAlert error={error} />;
  return (
    <>
      <div className="card-head"><h1>Notifications</h1><button className="btn btn-sm btn-secondary" onClick={reload}>Refresh</button></div>
      <p className="muted small">SMS and e-mail messages sent to you.</p>
      {(data ?? []).length === 0 ? <Empty title="No notifications" /> : data!.map((n) => (
        <div className="card" key={n.id}>
          <div className="row"><Badge value={n.channel === 'SMS' ? 'CREATED' : 'DRAFT'} label={n.channel} /><Badge value={n.status} /><span className="small muted">to {n.recipient} · {fmtDate(n.createdAt)} · attempts {n.attempts}</span></div>
          {n.subject && <h3>{n.subject}</h3>}
          <div>{n.body}</div>
        </div>
      ))}
    </>
  );
}

export function ProfilePage() {
  const profile = useLoad(() => api.get<Profile>('/api/candidates/me'));
  const consents = useLoad(() => api.get<Consent[]>('/api/candidates/me/consents'));
  if (profile.loading) return <Spinner />;
  if (profile.error || !profile.data) return <ErrorAlert error={profile.error} />;
  const p = profile.data;
  return (
    <>
      <h1>My profile</h1>
      <div className="grid grid-2">
        <div className="card">
          <h2>Verified identity</h2>
          <dl className="kv">
            <dt>NEID</dt><dd className="mono">{p.neid}</dd>
            <dt>Name</dt><dd>{p.fullName}</dd>
            <dt>Date of birth</dt><dd>{fmtDate(p.dateOfBirth, false)}</dd>
            <dt>Gender</dt><dd>{p.gender}</dd>
            <dt>Category</dt><dd>{p.category}{p.pwd ? ' · PwD' : ''}</dd>
            <dt>Identity reference</dt><dd className="mono">{p.maskedIdentityRef}</dd>
            <dt>Profile source</dt><dd>{p.profileSource} <Badge value={p.identityVerified ? 'VERIFIED' : 'PENDING'} /></dd>
            <dt>Registered</dt><dd>{fmtDate(p.registeredAt)}</dd>
          </dl>
        </div>
        <div className="card">
          <h2>Contact</h2>
          <dl className="kv"><dt>E-mail</dt><dd>{p.email}</dd><dt>Mobile</dt><dd>{p.mobile}</dd></dl>
          <h3>Verification history</h3>
          <table><tbody>{p.verificationHistory.map((v) => (
            <tr key={v.verificationRef ?? v.at}><td>{v.method.replace('_', ' ')}</td><td><Badge value={v.status} /></td><td className="mono small">{v.verificationRef}</td><td className="small">{fmtDate(v.at)}</td></tr>))}</tbody></table>
        </div>
      </div>
      <div className="card">
        <h2>Consent records</h2>
        <p className="muted small">Every consent you gave or refused, with its purpose and provider (DPDP Act, 2023).</p>
        <div className="table-wrap"><table>
          <thead><tr><th>Consent</th><th>Purpose</th><th>Provider</th><th>Decision</th><th>Recorded</th></tr></thead>
          <tbody>{(consents.data ?? []).map((c) => (
            <tr key={c.consentRef}><td><b>{c.consentType.replace(/_/g, ' ')}</b><div className="mono small muted">{c.consentRef}</div></td><td className="small">{c.purpose}</td>
              <td className="small">{c.provider}</td><td><Badge value={c.granted ? 'APPROVED' : 'REJECTED'} label={c.granted ? 'Granted' : 'Refused'} /></td><td className="small">{fmtDate(c.recordedAt)}</td></tr>))}</tbody>
        </table></div>
      </div>
    </>
  );
}
