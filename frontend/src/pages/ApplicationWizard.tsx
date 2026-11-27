import { useEffect, useMemo, useRef, useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import { api, newIdempotencyKey, rememberDigiLocker } from '../api';
import { Alert, Badge, ErrorAlert, Spinner, Stepper, fmtDate, rupees, takeFlash } from '../components/ui';
import type { ApplicationDetail, Order } from '../types';

const STEPS = ['Select examination', 'Documents', 'Eligibility', 'City preferences', 'Fee', 'Payment', 'Submit', 'Confirmation'];
const STEP_OF: Record<string, number> = {
  FETCH_DOCUMENTS: 1, CHECK_ELIGIBILITY: 2, AWAIT_REVIEW: 2, NONE: 2, SELECT_CITIES: 3, REVIEW_FEE: 4, PAY: 5, CONFIRM_WAIVER: 5, SUBMIT: 6, DONE: 7,
};
const QUAL: Record<string, string> = { CLASS_10: 'Class 10', CLASS_12: 'Class 12', GRADUATION: 'Graduation', POST_GRADUATION: 'Post-graduation' };

export function ApplicationWizard() {
  const { id } = useParams();
  const [params, setParams] = useSearchParams();
  const navigate = useNavigate();
  const [app, setApp] = useState<ApplicationDetail | null>(null);
  // After returning from DigiLocker, show the documents so the candidate can review them before continuing.
  const [view, setView] = useState<number | null>(() => (params.get('view') === 'documents' ? 1 : null));
  const [error, setError] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);
  const [flash, setFlashState] = useState(() => takeFlash());

  const load = async () => {
    try {
      setApp(await api.get<ApplicationDetail>(`/api/applications/${id}`));
    } catch (e) {
      setError(e);
    }
  };
  useEffect(() => { load(); /* eslint-disable-next-line react-hooks/exhaustive-deps */ }, [id]);
  useEffect(() => {
    if (params.get('view')) setParams({}, { replace: true });
  }, [params, setParams]);

  /** Runs an action; `stay` keeps the given step visible afterwards so its result can be reviewed. */
  const run = async (fn: () => Promise<ApplicationDetail | void>, msg?: string, stay?: number) => {
    setBusy(true);
    setError(null);
    setFlashState(null);
    try {
      const r = await fn();
      if (r) setApp(r); else await load();
      if (msg) setFlashState({ kind: 'success', message: msg });
      setView(stay ?? null);
    } catch (e) {
      setError(e);
      await load();
    } finally {
      setBusy(false);
    }
  };

  const current = app ? STEP_OF[app.nextStep] ?? 1 : 0;
  const shown = view ?? current;

  if (!app) return error ? <ErrorAlert error={error} /> : <Spinner />;
  return (
    <>
      <Link to="/applications" className="small no-print">← My applications</Link>
      <div className="card-head">
        <div>
          <h1>{app.exam.name}</h1>
          <div className="muted small">{app.exam.examBodyName} · NEID <span className="mono">{app.neid}</span> · Applications close {fmtDate(app.exam.applicationCloseAt)}</div>
        </div>
        <div className="row"><Badge value={app.status} /><Badge value={app.paymentStatus} /></div>
      </div>
      <Stepper steps={app.papers?.maxPapers ? STEPS.map((s, i) => (i === 3 ? 'Papers & cities' : s)) : STEPS} current={current} viewing={shown} onSelect={(i) => setView(i)} maxReachable={current} />
      {flash && <Alert kind={flash.kind} onClose={() => setFlashState(null)}>{flash.message}</Alert>}
      <ErrorAlert error={error} />
      {shown === 0 && <StepExam app={app} />}
      {shown === 1 && <StepDocuments app={app} busy={busy} onFetch={() => run(async () => {
        const a = await api.post<{ authorizationUrl: string; state: string }>(`/api/applications/${app.id}/documents/authorize`);
        rememberDigiLocker(a.state, { kind: 'application', id: app.id });
        navigate(a.authorizationUrl);
      })} onNext={() => setView(2)} />}
      {shown === 2 && <StepEligibility app={app} busy={busy} onNext={() => setView(3)}
        onEvaluate={() => run(() => api.post(`/api/applications/${app.id}/eligibility`), undefined, 2)} />}
      {shown === 3 && <StepCities app={app} busy={busy} onSave={(ids, papers) => run(() => api.put(`/api/applications/${app.id}/city-preferences`, { cityIds: ids, ...(app.papers?.maxPapers ? { paperCodes: papers } : {}) }), app.papers?.maxPapers ? 'Papers and city preferences saved' : 'City preferences saved')} />}
      {shown === 4 && <StepFee app={app} busy={busy} onNext={() => setView(5)} onAssess={() => run(() => api.post(`/api/applications/${app.id}/fee`), undefined, 4)} />}
      {shown === 5 && <StepPayment app={app} busy={busy} run={run} params={params} clearParams={() => setParams({}, { replace: true })} reload={load} />}
      {shown === 6 && <StepSubmit app={app} busy={busy} onSubmit={() => run(() => api.post(`/api/applications/${app.id}/submit`), 'Application submitted successfully')} />}
      {shown === 7 && <StepDone app={app} />}
    </>
  );
}

function StepExam({ app }: { app: ApplicationDetail }) {
  return (
    <div className="card">
      <h2>1. Examination selected</h2>
      <dl className="kv">
        <dt>Examination</dt><dd>{app.exam.name} ({app.exam.code})</dd>
        <dt>Conducting body</dt><dd>{app.exam.examBodyName}</dd>
        <dt>Language</dt><dd>{app.examLanguage}</dd>
        <dt>Declared qualification</dt><dd>{QUAL[app.declaredQualification ?? ''] ?? '—'}</dd>
        <dt>Linked NEID</dt><dd className="mono">{app.neid}</dd>
        <dt>Started</dt><dd>{fmtDate(app.createdAt)}</dd>
      </dl>
    </div>
  );
}

function StepDocuments({ app, busy, onFetch, onNext }: { app: ApplicationDetail; busy: boolean; onFetch: () => void; onNext: () => void }) {
  const locked = ['PAID', 'PENDING', 'WAIVED'].includes(app.paymentStatus) || ['SUBMITTED', 'CANCELLED'].includes(app.status);
  return (
    <div className="card">
      <h2>2. Retrieve and review documents</h2>
      <p className="muted">Your educational and category/PwD documents are fetched from DigiLocker with your consent. NOEP stores only document references and the details needed for eligibility.</p>
      <div className="table-wrap"><table>
        <thead><tr><th>Required document</th><th>Needed</th><th>Status</th></tr></thead>
        <tbody>{app.requiredDocuments.map((d) => <tr key={d.docType}><td>{d.label}</td><td>{d.mandatory ? 'Mandatory' : 'If applicable'}</td><td><Badge value={d.status} /></td></tr>)}</tbody>
      </table></div>
      {app.documents.length > 0 && <>
        <h3>Retrieved from DigiLocker · {fmtDate(app.documentsFetchedAt)}</h3>
        <div className="table-wrap"><table>
          <thead><tr><th>Document</th><th>Issued by</th><th>Name on document</th><th>Year</th><th>Marks</th><th>Verification</th></tr></thead>
          <tbody>{app.documents.map((d) => (
            <tr key={d.id}>
              <td><b>{d.docLabel}</b><div className="small muted">{d.qualification}</div><div className="mono small muted">{d.documentRef}</div></td>
              <td>{d.issuer}<div className="small muted">Issued {fmtDate(d.issueDate, false)}</div></td>
              <td>{d.nameOnDocument} {!d.nameMatchesProfile && <Badge value="UNVERIFIABLE" label="Name mismatch" />}</td>
              <td>{d.passingYear ?? '—'}</td><td>{d.percentage != null ? `${d.percentage}%` : '—'}</td>
              <td><Badge value={d.verificationStatus} /></td>
            </tr>))}</tbody>
        </table></div>
      </>}
      {app.requiredDocuments.some((d) => d.status === 'MISSING' && d.mandatory) &&
        <Alert kind="warning">A mandatory document was not found in DigiLocker. You can still check eligibility – the application will go to an officer for manual review.</Alert>}
      <div className="row" style={{ marginTop: '1rem' }}>
        {!locked && <button className="btn" disabled={busy} onClick={onFetch}>{app.documentsFetchedAt ? 'Fetch again from DigiLocker' : 'Fetch documents from DigiLocker'}</button>}
        {app.documentsFetchedAt && <button className="btn btn-secondary" onClick={onNext}>Continue to eligibility</button>}
      </div>
    </div>
  );
}

function StepEligibility({ app, busy, onEvaluate, onNext }: { app: ApplicationDetail; busy: boolean; onEvaluate: () => void; onNext: () => void }) {
  const e = app.eligibility;
  const locked = ['PAID', 'PENDING', 'WAIVED'].includes(app.paymentStatus) || ['SUBMITTED', 'CANCELLED'].includes(app.status);
  return (
    <div className="card">
      <div className="card-head"><h2>3. Eligibility</h2>{e && <Badge value={e.outcome} label={e.outcome === 'MANUAL_REVIEW' ? 'Manual review required' : e.outcome.replace('_', ' ')} />}</div>
      {!e && <p>The eligibility engine checks your verified profile and DigiLocker documents against the examination's published rules.</p>}
      {e && <>
        {e.outcome === 'ELIGIBLE' && <Alert kind="success" title="You are eligible">{e.reasons.join(' ')}</Alert>}
        {e.outcome === 'NOT_ELIGIBLE' && <Alert kind="error" title="You are not eligible for this examination"><ul>{e.reasons.map((r) => <li key={r}>{r}</li>)}</ul></Alert>}
        {e.outcome === 'MANUAL_REVIEW' && <Alert kind="warning" title={e.reviewStatus === 'PENDING' ? 'Awaiting review by an officer' : `Review ${e.reviewStatus?.toLowerCase()}`}>
          <ul>{e.reasons.map((r) => <li key={r}>{r}</li>)}</ul>
          {e.reviewNote && <div><b>Officer's note:</b> {e.reviewNote}</div>}
        </Alert>}
        <div className="small muted">Rule version {e.ruleVersionNo} · evaluated {fmtDate(e.evaluatedAt)}</div>
        <div style={{ marginTop: '.5rem' }}>{e.results.map((r, i) => (
          <div className="result-row" key={i}><div><Badge value={r.outcome} /></div><div><b>{r.description}</b><div className="small">{r.detail}</div></div></div>
        ))}</div>
      </>}
      {!locked && <div className="row" style={{ marginTop: '1rem' }}>
        <button className={e?.outcome === 'ELIGIBLE' ? 'btn btn-secondary' : 'btn'} disabled={busy || !app.documentsFetchedAt} onClick={onEvaluate}>{e ? 'Re-check eligibility' : 'Check eligibility'}</button>
        {app.status === 'ELIGIBLE' && <button className="btn" onClick={onNext}>Continue to city preferences</button>}
        {!app.documentsFetchedAt && <span className="small muted">Retrieve documents first.</span>}
      </div>}
      {locked && app.status === 'ELIGIBLE' && <button className="btn btn-secondary" style={{ marginTop: '1rem' }} onClick={onNext}>Continue</button>}
    </div>
  );
}

function PaperPicker({ app, picked, setPicked, editable }: { app: ApplicationDetail; picked: string[]; setPicked: (p: string[]) => void; editable: boolean }) {
  const ps = app.papers;
  const streams = useMemo(() => {
    const m = new Map<string, typeof ps.available>();
    ps.available.forEach((p) => { const k = p.stream || 'Papers'; m.set(k, [...(m.get(k) ?? []), p]); });
    return [...m.entries()];
  }, [ps.available]);
  const canEdit = editable && !ps.locked;
  const toggle = (code: string) => {
    if (!canEdit) return;
    if (picked.includes(code)) setPicked(picked.filter((c) => c !== code));
    else if (ps.maxPapers === 1) setPicked([code]);
    else if (picked.length < ps.maxPapers) setPicked([...picked, code]);
  };
  const nameOf = (code: string) => ps.available.find((p) => p.code === code)?.name ?? ps.selected.find((p) => p.code === code)?.name ?? code;
  return (
    <section className="paper-section">
      <div className="paper-head">
        <div>
          <h3>Papers / subjects</h3>
          <p className="muted small">Choose {ps.maxPapers === 1 ? 'one paper' : `up to ${ps.maxPapers} papers`}{ps.maxPapers > 1 ? ' – the first one is your primary paper' : ''}.{ps.feePerPaper && ps.maxPapers > 1 ? ' The fee is charged for each paper.' : ''}</p>
        </div>
        <span className={`badge ${picked.length ? 'badge-green' : 'badge-grey'}`}>{picked.length} / {ps.maxPapers} selected</span>
      </div>
      {ps.locked && <Alert kind="info">Papers are locked because the fee has been paid.</Alert>}
      {picked.length > 0 && <div className="paper-chosen">{picked.map((c, i) => (
        <span key={c} className="paper-pill"><b>{i === 0 ? 'Primary' : `Paper ${i + 1}`}</b> {c} – {nameOf(c)}
          {canEdit && <button type="button" aria-label={`Remove ${c}`} onClick={() => toggle(c)}>×</button>}</span>))}</div>}
      {canEdit && streams.map(([stream, list]) => (
        <div key={stream} className="paper-group">
          {streams.length > 1 && <div className="paper-stream">{stream}</div>}
          <div className="paper-grid">{list.map((p) => {
            const idx = picked.indexOf(p.code);
            const full = idx < 0 && picked.length >= ps.maxPapers && ps.maxPapers > 1;
            return (
              <button type="button" key={p.code} className={`paper-opt ${idx >= 0 ? 'on' : ''}`} aria-pressed={idx >= 0} disabled={full} onClick={() => toggle(p.code)}>
                <span className="paper-code mono">{p.code}</span><span className="paper-name">{p.name}</span>
                {idx >= 0 && <span className="paper-tick">{ps.maxPapers > 1 ? idx + 1 : '✓'}</span>}
              </button>);
          })}</div>
        </div>
      ))}
    </section>
  );
}

function StepCities({ app, busy, onSave }: { app: ApplicationDetail; busy: boolean; onSave: (ids: number[], papers: string[]) => void }) {
  const hasPapers = (app.papers?.maxPapers ?? 0) > 0;
  const [papers, setPapers] = useState<string[]>(() => app.papers?.selected.map((p) => p.code) ?? []);
  useEffect(() => setPapers(app.papers?.selected.map((p) => p.code) ?? []), [app.papers]);
  const [picked, setPicked] = useState<number[]>(() => app.cityPreferences.map((p) => p.cityId));
  useEffect(() => setPicked(app.cityPreferences.map((p) => p.cityId)), [app.cityPreferences]);
  const max = Math.min(3, app.availableCities.length);
  const byId = useMemo(() => new Map(app.availableCities.map((c) => [c.id, c])), [app.availableCities]);
  const editable = app.status === 'ELIGIBLE';
  const move = (i: number, d: number) => { const n = [...picked]; [n[i], n[i + d]] = [n[i + d], n[i]]; setPicked(n); };
  return (
    <div className="card">
      <h2>4. {hasPapers ? 'Papers and city preferences' : 'Examination city preferences'}</h2>
      {hasPapers && <PaperPicker app={app} picked={papers} setPicked={setPapers} editable={editable} />}
      {hasPapers && <h3 style={{ marginTop: '1.25rem' }}>Examination cities</h3>}
      <p className="muted">Choose up to {max} cities in order of preference. This is a preference only – the actual centre and seat are allotted later by the scheduling system.</p>
      <div className="grid grid-2">
        <div>
          <h3>Your order</h3>
          {picked.length === 0 && <div className="muted small">No city selected yet.</div>}
          <ol className="pref-list">{picked.map((cid, i) => (
            <li key={cid}><span className="pref-num">{i + 1}</span><span style={{ flex: 1 }}>{byId.get(cid)?.cityName ?? 'No longer offered'} <span className="muted small">{byId.get(cid)?.stateName}</span></span>
              {editable && <>
                <button className="btn btn-sm btn-secondary" disabled={i === 0} onClick={() => move(i, -1)} aria-label="Move up">↑</button>
                <button className="btn btn-sm btn-secondary" disabled={i === picked.length - 1} onClick={() => move(i, 1)} aria-label="Move down">↓</button>
                <button className="btn btn-sm btn-secondary" onClick={() => setPicked(picked.filter((x) => x !== cid))}>Remove</button>
              </>}
            </li>))}</ol>
        </div>
        {editable && <div>
          <h3>Available cities</h3>
          <div className="row">{app.availableCities.filter((c) => !picked.includes(c.id)).map((c) => (
            <button key={c.id} className="btn btn-sm btn-secondary" disabled={picked.length >= max} onClick={() => setPicked([...picked, c.id])}>+ {c.cityName}</button>
          ))}</div>
        </div>}
      </div>
      {editable && <button className="btn" style={{ marginTop: '1rem' }} disabled={busy || picked.length === 0 || (hasPapers && papers.length === 0)} onClick={() => onSave(picked, papers)}>{hasPapers ? 'Save papers and cities' : 'Save preferences'}</button>}
      {editable && hasPapers && papers.length === 0 && <span className="small muted" style={{ marginLeft: '.75rem' }}>Select at least one paper.</span>}
      {!editable && app.status !== 'SUBMITTED' && <Alert kind="info">City preferences can be chosen once you are eligible.</Alert>}
    </div>
  );
}

function StepFee({ app, busy, onAssess, onNext }: { app: ApplicationDetail; busy: boolean; onAssess: () => void; onNext: () => void }) {
  const f = app.fee;
  return (
    <div className="card">
      <h2>5. Examination fee</h2>
      <p className="muted">The fee is calculated by NOEP from the examination's fee rules and your verified category – it cannot be changed in the browser.</p>
      {f ? <>
        <dl className="kv">
          {(f.papers ?? 1) > 1 && <><dt>Papers</dt><dd>{f.papers} papers × {rupees(f.perPaperFeePaise)} per paper (after concession)</dd></>}
          <dt>Standard fee</dt><dd>{rupees(f.baseFeePaise)}{(f.papers ?? 1) > 1 ? ` (${f.papers} papers)` : ''}</dd>
          <dt>Concession</dt><dd>{f.appliedRule ? `${f.appliedRuleDescription} (−${rupees(f.discountPaise)})` : 'None applicable'}</dd>
          {f.matchedRules.length > 1 && <><dt>Other matching rules</dt><dd className="small">{f.matchedRules.map((m) => `${m.description}: ${rupees(m.resultingFeePaise)}`).join('; ')} – the most beneficial is applied</dd></>}
          <dt>Payable</dt><dd className="fee-total">{f.zeroFee ? 'No fee payable' : rupees(f.finalFeePaise)}</dd>
          <dt>Assessed</dt><dd className="small">{fmtDate(f.assessedAt)}</dd>
        </dl>
      </> : <p>The fee has not been calculated yet.</p>}
      <div className="row">
        {app.status === 'ELIGIBLE' && !['PAID', 'WAIVED', 'PENDING'].includes(app.paymentStatus) &&
          <button className={f ? 'btn btn-secondary' : 'btn'} disabled={busy || !app.cityPreferences.length} onClick={onAssess}>{f ? 'Recalculate fee' : 'Calculate my fee'}</button>}
        {f && app.status === 'ELIGIBLE' && <button className="btn" onClick={onNext}>{f.zeroFee ? 'Continue' : 'Continue to payment'}</button>}
      </div>
      {!app.cityPreferences.length && <div className="small muted">Save your city preferences first.</div>}
    </div>
  );
}

function StepPayment({ app, busy, run, params, clearParams, reload }: {
  app: ApplicationDetail; busy: boolean; run: (fn: () => Promise<ApplicationDetail | void>, msg?: string) => Promise<void>;
  params: URLSearchParams; clearParams: () => void; reload: () => Promise<void>;
}) {
  const returned = params.get('payment');
  const result = params.get('result');
  const [checking, setChecking] = useState(false);
  const [status, setStatus] = useState<Order | null>(null);
  const polled = useRef(false);

  // After returning from MockPay: poll our backend (never trust the redirect), then fall back to a status enquiry.
  useEffect(() => {
    if (!returned || polled.current) return;
    polled.current = true;
    (async () => {
      setChecking(true);
      try {
        let o = await api.get<Order>(`/api/payments/${returned}`);
        if (result === 'CANCEL' && o.status === 'CREATED') {
          o = await api.post<Order>(`/api/payments/${returned}/cancel`);
        } else {
          for (let i = 0; i < 6 && ['CREATED', 'PENDING'].includes(o.status); i++) {
            await new Promise((r) => setTimeout(r, 1000));
            o = await api.get<Order>(`/api/payments/${returned}`);
          }
          if (['CREATED', 'PENDING'].includes(o.status)) o = await api.post<Order>(`/api/payments/${returned}/refresh`);
        }
        setStatus(o);
      } finally {
        setChecking(false);
        clearParams();
        await reload();
      }
    })();
  }, [returned, result, clearParams, reload]);

  const f = app.fee;
  const latest = app.payments[0];
  const startPayment = () => run(async () => {
    const o = await api.post<Order>(`/api/applications/${app.id}/payments`, undefined, { 'Idempotency-Key': newIdempotencyKey(`app${app.id}`) });
    if (o.status === 'PAID') return;
    sessionStorage.setItem(`noep.pay.${o.providerOrderId}`, JSON.stringify({ applicationId: app.id, orderRef: o.orderRef }));
    window.location.assign(o.checkoutUrl!);
  });

  return (
    <div className="card">
      <h2>6. Payment</h2>
      {checking && <Spinner label="Confirming your payment with the payment gateway…" />}
      {status && status.status === 'PAID' && <Alert kind="success" title="Payment confirmed">Receipt {status.receiptNumber} · {rupees(status.amountPaise)}</Alert>}
      {status && status.status === 'FAILED' && <Alert kind="error" title="Payment failed">{status.failureReason} You can try again.</Alert>}
      {status && status.status === 'PENDING' && <Alert kind="warning" title="Payment pending">Your bank has not confirmed the payment yet. Check the status again in a few seconds.</Alert>}
      {status && status.status === 'CANCELLED' && <Alert kind="info" title="Payment cancelled">No money was taken. You can pay whenever you are ready.</Alert>}
      {status && status.status === 'CREATED' && <Alert kind="warning" title="Waiting for confirmation">We have not received confirmation from the gateway yet. Use “Check payment status”.</Alert>}

      {f?.zeroFee ? (
        app.paymentStatus === 'WAIVED'
          ? <Alert kind="success" title="Fee waived">No payment is required for this application ({f.appliedRuleDescription}).</Alert>
          : <>
              <Alert kind="info" title="No fee payable">{f.appliedRuleDescription}. No payment transaction will be created.</Alert>
              <button className="btn" disabled={busy || app.status !== 'ELIGIBLE'} onClick={() => run(() => api.post(`/api/applications/${app.id}/fee-waiver`), 'Fee waiver confirmed')}>Confirm fee waiver</button>
            </>
      ) : (
        <>
          <dl className="kv"><dt>Amount payable</dt><dd className="fee-total">{rupees(f?.finalFeePaise)}</dd><dt>Payment status</dt><dd><Badge value={app.paymentStatus} /></dd></dl>
          <div className="row" style={{ marginTop: '.75rem' }}>
            {['NOT_STARTED', 'FAILED', 'CANCELLED'].includes(app.paymentStatus) && app.status === 'ELIGIBLE' &&
              <button className="btn" disabled={busy || !f} onClick={startPayment}>{app.paymentStatus === 'NOT_STARTED' ? `Pay ${rupees(f?.finalFeePaise)}` : 'Retry payment'}</button>}
            {latest && ['CREATED', 'PENDING'].includes(latest.status) &&
              <button className="btn btn-secondary" disabled={busy} onClick={() => run(async () => { setStatus(await api.post<Order>(`/api/payments/${latest.orderRef}/refresh`)); })}>Check payment status</button>}
            {latest?.receiptNumber && <Link className="btn btn-secondary" to={`/payments/${latest.orderRef}/receipt`}>View receipt</Link>}
          </div>
        </>
      )}
      {app.payments.length > 0 && <>
        <h3>Payment history</h3>
        <div className="table-wrap"><table>
          <thead><tr><th>Attempt</th><th>Order</th><th>Amount</th><th>Status</th><th>Details</th><th>Created</th></tr></thead>
          <tbody>{app.payments.map((o) => (
            <tr key={o.orderRef}><td>#{o.attemptNo}</td><td className="mono small">{o.orderRef}</td><td>{rupees(o.amountPaise)}</td><td><Badge value={o.status} /></td>
              <td className="small">{o.receiptNumber ? `Receipt ${o.receiptNumber}` : o.failureReason ?? ''}{o.transactions.map((t) => <div key={t.providerPaymentId} className="muted">{t.method} · {t.status} · via {t.source.toLowerCase().replace('_', ' ')}</div>)}</td>
              <td className="small">{fmtDate(o.createdAt)}</td></tr>))}</tbody>
        </table></div>
      </>}
    </div>
  );
}

function StepSubmit({ app, busy, onSubmit }: { app: ApplicationDetail; busy: boolean; onSubmit: () => void }) {
  return (
    <div className="card">
      <h2>7. Review and submit</h2>
      <dl className="kv">
        <dt>NEID</dt><dd className="mono">{app.neid}</dd>
        <dt>Examination</dt><dd>{app.exam.name}</dd>
        <dt>Eligibility</dt><dd><Badge value={app.eligibilityStatus} /></dd>
        {app.papers?.maxPapers > 0 && <><dt>Papers</dt><dd>{app.papers.selected.map((p) => `${p.code} – ${p.name}`).join('  ·  ') || '—'}</dd></>}
        <dt>City preferences</dt><dd>{app.cityPreferences.map((p) => `${p.priority}. ${p.cityName}`).join('  ·  ') || '—'}</dd>
        <dt>Fee</dt><dd>{app.fee ? (app.fee.zeroFee ? 'No fee (waived)' : rupees(app.fee.finalFeePaise)) : '—'} <Badge value={app.paymentStatus} /></dd>
      </dl>
      {app.submissionBlockers.length > 0
        ? <Alert kind="warning" title="Before you can submit"><ul>{app.submissionBlockers.map((b) => <li key={b}>{b}</li>)}</ul></Alert>
        : <Alert kind="info">Everything is ready. After submission your application details can no longer be changed.</Alert>}
      <button className="btn btn-success" disabled={busy || app.submissionBlockers.length > 0} onClick={onSubmit}>Submit application</button>
    </div>
  );
}

function StepDone({ app }: { app: ApplicationDetail }) {
  return (
    <div className="card" style={{ textAlign: 'center' }}>
      <h2>Application submitted</h2>
      <p className="muted">Application number</p>
      <div className="neid">{app.applicationNumber}</div>
      <p>Submitted {fmtDate(app.submittedAt)} · NEID <span className="mono">{app.neid}</span></p>
      <Link className="btn" to={`/applications/${app.id}/receipt`}>View / print confirmation</Link>
    </div>
  );
}
