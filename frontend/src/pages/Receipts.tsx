import { Link, useParams } from 'react-router-dom';
import { api } from '../api';
import { Badge, ErrorAlert, Spinner, fmtDate, rupees, useLoad } from '../components/ui';
import type { ApplicationDetail, Receipt } from '../types';

export function ApplicationReceipt() {
  const { id } = useParams();
  const { data: a, error, loading } = useLoad(() => api.get<ApplicationDetail>(`/api/applications/${id}`), [id]);
  if (loading) return <Spinner />;
  if (error || !a) return <ErrorAlert error={error} />;
  const paid = a.payments.find((p) => p.status === 'PAID' || p.status === 'REFUNDED');
  return (
    <div className="receipt">
      <div className="row no-print"><Link to={`/applications/${a.id}`} className="small">← Back</Link><span className="spacer" /><button className="btn btn-sm" onClick={() => window.print()}>Print</button></div>
      <div className="card">
        <div className="card-head"><div><h1>Application confirmation</h1><div className="muted">National Online Examination Platform</div></div><Badge value={a.status} /></div>
        {a.status !== 'SUBMITTED' && <p><b>This application has not been submitted.</b></p>}
        <dl className="kv">
          <dt>Application number</dt><dd className="mono">{a.applicationNumber ?? '—'}</dd>
          <dt>NEID</dt><dd className="mono">{a.neid}</dd>
          <dt>Candidate</dt><dd>{a.candidateName}</dd>
          <dt>Examination</dt><dd>{a.exam.name} ({a.exam.code})</dd>
          <dt>Conducting body</dt><dd>{a.exam.examBodyName}</dd>
          <dt>Language</dt><dd>{a.examLanguage}</dd>
          <dt>Eligibility</dt><dd>{a.eligibilityStatus} (rule version {a.eligibility?.ruleVersionNo}{a.eligibility?.reviewStatus === 'APPROVED' ? ', approved after manual review' : ''})</dd>
          {a.papers?.selected.length > 0 && <><dt>Papers</dt><dd>{a.papers.selected.map((p) => `${p.code} – ${p.name}`).join('; ')}</dd></>}
          <dt>City preferences</dt><dd>{a.cityPreferences.map((p) => `${p.priority}. ${p.cityName}, ${p.stateName}`).join('; ')}</dd>
          <dt>Fee</dt><dd>{a.fee?.zeroFee ? 'No fee payable (waived)' : rupees(a.fee?.finalFeePaise)}</dd>
          <dt>Payment</dt><dd>{a.paymentStatus}{paid ? ` · receipt ${paid.receiptNumber} · order ${paid.orderRef}` : ''}</dd>
          <dt>Submitted on</dt><dd>{fmtDate(a.submittedAt)}</dd>
        </dl>
        <p className="small muted" style={{ marginTop: '1rem' }}>City preference is not a confirmation of the examination centre. Your admit card will show the allotted centre.</p>
      </div>
    </div>
  );
}

export function PaymentReceipt() {
  const { orderRef } = useParams();
  const { data: r, error, loading } = useLoad(() => api.get<Receipt>(`/api/payments/${orderRef}/receipt`), [orderRef]);
  if (loading) return <Spinner />;
  if (error || !r) return <ErrorAlert error={error} />;
  return (
    <div className="receipt">
      <div className="row no-print"><Link to="/payments" className="small">← Payments</Link><span className="spacer" /><button className="btn btn-sm" onClick={() => window.print()}>Print</button></div>
      <div className="card">
        <h1>Payment receipt</h1>
        <dl className="kv">
          <dt>Receipt number</dt><dd className="mono">{r.receiptNumber}</dd>
          <dt>Amount</dt><dd className="fee-total">{rupees(r.amountPaise)}</dd>
          <dt>Paid on</dt><dd>{fmtDate(r.paidAt)}</dd>
          <dt>Method</dt><dd>{r.method}</dd>
          <dt>Order / payment</dt><dd className="mono small">{r.orderRef} · {r.providerPaymentId}</dd>
          <dt>Candidate</dt><dd>{r.candidateName} (NEID <span className="mono">{r.neid}</span>)</dd>
          <dt>Examination</dt><dd>{r.examName}</dd>
        </dl>
      </div>
    </div>
  );
}
