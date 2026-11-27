import { useState } from 'react';
import { useParams } from 'react-router-dom';
import { api } from '../../api';
import { ErrorAlert, Spinner, useLoad } from '../../components/ui';

interface MockOrder { orderId: string; amount: string; currency: string; receipt: string; status: string; merchant: string; description: string }

/** SIMULATED hosted payment page (stands in for a Razorpay-like checkout). */
export function MockPayCheckout() {
  const { orderId } = useParams();
  const { data, error, loading } = useLoad(() => api.get<MockOrder>(`/mock-gateway/payments/orders/${orderId}`), [orderId]);
  const [method, setMethod] = useState('UPI');
  const [webhookMode, setWebhookMode] = useState('NORMAL');
  const [busy, setBusy] = useState(false);
  const [err, setErr] = useState<unknown>(null);
  const ctx = JSON.parse(sessionStorage.getItem(`noep.pay.${orderId}`) ?? 'null') as { applicationId: number; orderRef: string } | null;

  const act = async (outcome: 'SUCCESS' | 'FAIL' | 'PENDING' | 'CANCEL') => {
    setBusy(true);
    try {
      await api.post(`/mock-gateway/payments/orders/${orderId}/pay`, { method, outcome, webhookMode });
      const back = ctx ? `/applications/${ctx.applicationId}?payment=${ctx.orderRef}&result=${outcome}` : '/payments';
      window.location.assign(back);
    } catch (e) {
      setErr(e);
      setBusy(false);
    }
  };

  return (
    <div className="external mockpay">
      <div className="external-card">
        <div className="external-head">💳 Secure Checkout</div>
        <div className="external-body">
          {loading && <Spinner />}
          <ErrorAlert error={error || err} />
          {data && (
            <>
              <div className="muted small">{data.merchant}</div>
              <div style={{ fontSize: '2rem', fontWeight: 800 }}>₹{data.amount}</div>
              <div className="small">{data.description} · Ref {data.receipt}</div>
              {data.status === 'paid' ? <p><b>This order has already been paid.</b></p> : (
                <>
                  <div className="methods">
                    {['UPI', 'CARD', 'NETBANKING'].map((m) => (
                      <button key={m} className={`method ${method === m ? 'selected' : ''}`} onClick={() => setMethod(m)}>
                        {m === 'UPI' ? 'UPI' : m === 'CARD' ? 'Card' : 'Net banking'}
                      </button>
                    ))}
                  </div>
                  <label className="field">
                    <span className="field-label small">Payment confirmation (webhook)</span>
                    <select value={webhookMode} onChange={(e) => setWebhookMode(e.target.value)}>
                      <option value="NORMAL">Deliver once (normal)</option>
                      <option value="DUPLICATE">Deliver 3 times (duplicate callbacks)</option>
                      <option value="DELAYED">Deliver after a delay</option>
                      <option value="NONE">Never deliver (missing callback)</option>
                    </select>
                  </label>
                  <div className="row">
                    <button className="btn btn-success" disabled={busy} onClick={() => act('SUCCESS')}>Pay ₹{data.amount}</button>
                    <button className="btn btn-danger" disabled={busy} onClick={() => act('FAIL')}>Decline payment</button>
                    <button className="btn btn-secondary" disabled={busy} onClick={() => act('PENDING')}>Leave pending</button>
                    <button className="link" disabled={busy} onClick={() => act('CANCEL')}>Cancel payment</button>
                  </div>
                </>
              )}
            </>
          )}
        </div>
      </div>
    </div>
  );
}
