import { useSearchParams } from 'react-router-dom';
import { api, downloadFile } from '../api';
import { Badge, ErrorAlert, Spinner, fmtDate, useLoad } from '../components/ui';

/* eslint-disable @typescript-eslint/no-explicit-any */

/** Candidate dashboard: examination centre and admit card for every submitted application. */
export function MyCentres() {
  const list = useLoad(() => api.get<any[]>('/api/candidates/me/allocations'));
  if (list.loading) return null;
  if (list.error) return <ErrorAlert error={list.error} />;
  if (!list.data || !list.data.length) return null;
  const items = list.data;
  return (
    <>
      <div className="section-head"><h2>Examination centre and admit card</h2></div>
      <div className="app-list">{items.map((x: any) => x.card ? (
        <div key={x.applicationId} className="card app-card admit-card">
          <div className="app-card-top"><div><div className="small muted">{x.examCode}</div><h3>{x.examName}</h3></div><Badge value="ALLOCATED" label="Centre allotted" /></div>
          <dl className="kv small">
            <dt>Centre</dt><dd><b>{x.card.centreName}</b><div className="muted">{x.card.address}</div></dd>
            <dt>Shift</dt><dd>{x.card.shiftCode} · {fmtDate(x.card.startsAt)}</dd>
            <dt>Report by</dt><dd><b>{fmtDate(x.card.reportingAt)}</b></dd>
            <dt>Seat</dt><dd className="mono">{x.card.seat}</dd>
          </dl>
          <div className="app-card-foot"><span className="small muted">Admit card <span className="mono">{x.card.cardNo}</span> · issued {fmtDate(x.card.issuedAt)}</span>
            <button className="btn btn-sm" onClick={() => downloadFile(`/api/candidates/me/admit-cards/${x.card.cardNo}/pdf`, `admit-card-${x.card.cardNo}.pdf`)}>Download admit card (PDF)</button></div>
        </div>
      ) : (
        <div key={x.applicationId} className="card app-card app-blocked">
          <div className="app-card-top"><div><div className="small muted">{x.examCode}</div><h3>{x.examName}</h3></div><Badge value={x.status} label={x.status === 'PENDING' ? 'Being arranged' : 'Not yet allotted'} /></div>
          <p className="small muted" style={{ margin: 0 }}>{x.message}</p>
        </div>
      ))}</div>
    </>
  );
}

/** Public page opened by scanning the QR code on an admit card (centre entry check). */
export function VerifyAdmitCard() {
  const [params] = useSearchParams();
  const token = params.get('token') ?? '';
  const res = useLoad(() => (token ? api.get<any>(`/api/public/admit-cards/verify?token=${encodeURIComponent(token)}`) : Promise.resolve(null)), [token]);
  return (
    <div style={{ maxWidth: 560, margin: '2rem auto' }}>
      <h1>Admit card verification</h1>
      {!token ? <p className="muted">Scan the QR code printed on an NOEP admit card to check it.</p>
        : res.loading ? <Spinner /> : res.error ? <ErrorAlert error={res.error} /> : (
          <div className={`card verify-result ${res.data.valid ? 'verify-ok' : 'verify-bad'}`}>
            <div className="verify-icon" aria-hidden>{res.data.valid ? '✅' : '⛔'}</div>
            <h2>{res.data.message}</h2>
            {res.data.cardNo && <dl className="kv small" style={{ textAlign: 'left' }}>
              <dt>Admit card</dt><dd className="mono">{res.data.cardNo} <Badge value={res.data.status} /></dd>
              <dt>Candidate</dt><dd>{res.data.candidate}</dd>
              <dt>Examination</dt><dd>{res.data.examName}</dd>
              <dt>Centre</dt><dd>{res.data.centre}, {res.data.city}</dd>
              <dt>Shift</dt><dd>{res.data.shift}</dd>
              <dt>Seat</dt><dd className="mono">{res.data.seat}</dd>
            </dl>}
            <p className="small muted">Match the photo identity document with the candidate before allowing entry.</p>
          </div>)}
    </div>
  );
}
