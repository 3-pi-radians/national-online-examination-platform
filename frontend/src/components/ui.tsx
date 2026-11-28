import { useEffect, useState, type ReactNode } from 'react';
import { ApiError } from '../api';

export function Alert({ kind = 'info', title, children, onClose }: { kind?: 'info' | 'success' | 'error' | 'warning'; title?: string; children?: ReactNode; onClose?: () => void }) {
  return (
    <div className={`alert alert-${kind}`} role={kind === 'error' ? 'alert' : 'status'}>
      <div>
        {title && <strong>{title}</strong>}
        {children && <div>{children}</div>}
      </div>
      {onClose && <button className="link" onClick={onClose} aria-label="Dismiss">✕</button>}
    </div>
  );
}

export function ErrorAlert({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  if (!error) return null;
  const e = error instanceof ApiError ? error : new ApiError(0, 'ERROR', String((error as Error)?.message ?? error));
  const fields = e.details?.fields as Record<string, string> | undefined;
  const blockers = e.details?.blockers as string[] | undefined;
  const ruleErrors = e.details?.errors as string[] | undefined;
  return (
    <Alert kind="error" title={e.message}>
      {fields && <ul>{Object.entries(fields).map(([f, m]) => <li key={f}><b>{f}</b>: {m}</li>)}</ul>}
      {blockers && <ul>{blockers.map((b) => <li key={b}>{b}</li>)}</ul>}
      {ruleErrors && <ul>{ruleErrors.map((b) => <li key={b}>{b}</li>)}</ul>}
      <div className="muted small">Code: {e.code}</div>
      {onRetry && <button className="btn btn-sm" onClick={onRetry}>Try again</button>}
    </Alert>
  );
}

export function Spinner({ label = 'Loading…' }: { label?: string }) {
  return <div className="spinner" role="status"><span className="spin" aria-hidden /> {label}</div>;
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return <div className="empty"><div className="empty-title">{title}</div>{children}</div>;
}

const TONE: Record<string, string> = {
  ALLOCATED: 'green', VALID: 'green', COMPLETED: 'green', PENDING_APPROVAL: 'amber', FALLBACK: 'amber', PREVIEW: 'blue', DISCARDED: 'grey', REPLACED: 'grey', NOT_YET_ALLOCATED: 'blue', AUTO: 'blue', MANUAL: 'amber',
  ELIGIBLE: 'green', PASS: 'green', PAID: 'green', SUBMITTED: 'green', VERIFIED: 'green', SUCCESS: 'green', SENT: 'green', WAIVED: 'green', APPROVED: 'green', PROCESSED: 'green',
  NOT_ELIGIBLE: 'red', FAIL: 'red', FAILED: 'red', REJECTED: 'red', CANCELLED: 'grey', GAVE_UP: 'red', MISSING: 'amber', UNVERIFIABLE: 'amber',
  UNDER_REVIEW: 'amber', MANUAL_REVIEW: 'amber', PENDING: 'amber', QUEUED: 'amber', CREATED: 'blue', DRAFT: 'blue', DOCUMENTS_FETCHED: 'blue',
  APPLIED: 'blue', SUSPENDED: 'amber', REVOKED: 'red', UNDER_MODERATION: 'amber', SUPERSEDED: 'grey', ARCHIVED: 'grey',
  FROZEN: 'purple', ENCRYPTED: 'purple', SCHEDULED: 'blue', RELEASED: 'green', AWAITING_APPROVALS: 'amber', THRESHOLD_MET: 'blue',
  DISPATCHED: 'blue', ACKNOWLEDGED: 'green', KEY_RELEASED: 'green', VERIFICATION_FAILED: 'red', BLOCKED: 'red', ACTIVE: 'green',
  DECRYPT_ONLY: 'grey', VERIFIED_SIMULATED: 'green', SIMULATED_SENT: 'green', APPROVE: 'green', DECLINE: 'red', REQUEST_CHANGES: 'amber',
  NOT_STARTED: 'grey', NOT_APPLICABLE: 'grey', NOT_FETCHED: 'grey', NOT_PROVIDED: 'grey', REFUNDED: 'purple', OPEN: 'green', CLOSED: 'grey',
};

export function Badge({ value, label }: { value?: string | null; label?: string }) {
  if (!value) return <span className="badge badge-grey">—</span>;
  return <span className={`badge badge-${TONE[value] ?? 'blue'}`}>{label ?? value.replace(/_/g, ' ')}</span>;
}

export function Stepper({ steps, current, onSelect, maxReachable, viewing }: { steps: string[]; current: number; onSelect?: (i: number) => void; maxReachable?: number; viewing?: number }) {
  return (
    <ol className="stepper">
      {steps.map((s, i) => {
        const state = i < current ? 'done' : i === current ? 'active' : 'todo';
        const clickable = onSelect && (maxReachable === undefined || i <= maxReachable);
        const isViewed = (viewing ?? current) === i;
        return (
          <li key={s} className={`step step-${state} ${isViewed ? 'step-viewing' : ''}`}>
            <button type="button" disabled={!clickable} aria-current={isViewed ? 'step' : undefined} onClick={() => clickable && onSelect?.(i)}>
              <span className="step-num">{state === 'done' ? '✓' : i + 1}</span>
              <span className="step-label">{s}</span>
            </button>
          </li>
        );
      })}
    </ol>
  );
}

/** Labelled form control. Hint/error text sits outside the <label> so it is not part of the accessible name. */
export function Field({ label, hint, error, children }: { label: string; hint?: string; error?: string; children: ReactNode }) {
  return (
    <div className={`field ${error ? 'field-error' : ''}`}>
      <label className="field-inner">
        <span className="field-label">{label}</span>
        {children}
      </label>
      {hint && !error && <span className="field-hint">{hint}</span>}
      {error && <span className="field-msg" role="alert">{error}</span>}
    </div>
  );
}

export function fmtDate(iso?: string | null, withTime = true) {
  if (!iso) return '—';
  const d = new Date(iso);
  return withTime
    ? d.toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata' })
    : d.toLocaleDateString('en-IN', { dateStyle: 'medium', timeZone: 'Asia/Kolkata' });
}

export function rupees(paise?: number | null) {
  if (paise === undefined || paise === null) return '—';
  return '₹' + (paise / 100).toLocaleString('en-IN', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
}

/** Small data-loading hook with loading/error/reload. */
export function useLoad<T>(loader: () => Promise<T>, deps: unknown[] = []) {
  const [data, setData] = useState<T | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [loading, setLoading] = useState(true);
  const [tick, setTick] = useState(0);
  useEffect(() => {
    let alive = true;
    setLoading(true);
    setError(null);
    loader().then((d) => alive && setData(d)).catch((e) => alive && setError(e)).finally(() => alive && setLoading(false));
    return () => { alive = false; };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [...deps, tick]);
  return { data, setData, error, loading, reload: () => setTick((t) => t + 1) };
}

/** One-shot message carried across a redirect (e.g. returning from DigiLocker or MockPay). */
export function setFlash(kind: 'success' | 'error' | 'info' | 'warning', message: string) {
  sessionStorage.setItem('noep.flash', JSON.stringify({ kind, message }));
}
export function takeFlash(): { kind: 'success' | 'error' | 'info' | 'warning'; message: string } | null {
  const raw = sessionStorage.getItem('noep.flash');
  sessionStorage.removeItem('noep.flash');
  return raw ? JSON.parse(raw) : null;
}
