import { useState, type ReactNode } from 'react';
import { Alert, ErrorAlert } from '../../components/ui';

/** busy / error / success-message handling for buttons that call the API. */
export function useAction() {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [msg, setMsg] = useState<string | null>(null);
  const run = async <T,>(fn: () => Promise<T>, success?: string): Promise<T | undefined> => {
    setBusy(true); setError(null); setMsg(null);
    try {
      const r = await fn();
      if (success) setMsg(success);
      return r;
    } catch (e) {
      setError(e);
      return undefined;
    } finally {
      setBusy(false);
    }
  };
  const feedback = <>{msg && <Alert kind="success" onClose={() => setMsg(null)}>{msg}</Alert>}<ErrorAlert error={error} /></>;
  return { busy, error, msg, run, setMsg, setError, feedback };
}

export function Tabs<T extends string>({ value, onChange, tabs }: { value: T; onChange: (v: T) => void; tabs: [T, string][] }) {
  return (
    <div className="segmented" role="tablist" style={{ marginBottom: '1rem' }}>
      {tabs.map(([k, label]) => <button key={k} role="tab" aria-selected={value === k} className={value === k ? 'on' : ''} onClick={() => onChange(k)}>{label}</button>)}
    </div>
  );
}

export function Section({ title, actions, children }: { title: string; actions?: ReactNode; children: ReactNode }) {
  return (
    <div className="card">
      <div className="card-head"><h2 style={{ margin: 0 }}>{title}</h2>{actions && <div className="row">{actions}</div>}</div>
      {children}
    </div>
  );
}

export const csv = (xs?: string[] | null) => (xs && xs.length ? xs.join(', ') : '—');

/** Renders a sealed/preview paper or answer key document (JSON from the vault) in readable form. */
export function PaperDocument({ doc }: { doc: any }) {
  if (!doc) return null;
  const isKey = doc.document === 'ANSWER_KEY';
  return (
    <div className="paper-doc">
      <div className="paper-doc-head">
        <div><b>{doc.title}</b> · Set {doc.set} · v{doc.paperVersion}</div>
        <div className="small muted">{doc.examCode} / {doc.paperCode} · {doc.durationMinutes} min · {doc.totalMarks} marks{doc.revision ? ` · revision ${doc.revision}` : ''}</div>
        {doc.instructions && <div className="small">{doc.instructions}</div>}
      </div>
      {(doc.sections ?? []).map((s: any) => (
        <div key={s.code} className="paper-doc-section">
          <div className="paper-doc-section-title">Section {s.code} – {s.title} <span className="muted small">({s.questionCount} questions{s.attempt ? `, attempt ${s.attempt}` : ''})</span></div>
          {s.instructions && <div className="small muted">{s.instructions}</div>}
          {isKey && s.evaluationInstruction && <div className="small muted">{s.evaluationInstruction}</div>}
          <ol className="paper-doc-q">
            {(isKey ? s.answers : s.questions).map((q: any) => (
              <li key={q.q} value={q.q}>
                {isKey ? <AnswerLine a={q} /> : <QuestionLine q={q} />}
              </li>
            ))}
          </ol>
        </div>
      ))}
    </div>
  );
}

function QuestionLine({ q }: { q: any }) {
  const c = q.content ?? {};
  return (
    <div>
      <div>{c.stem ?? <><b>Assertion:</b> {c.assertion}<br /><b>Reason:</b> {c.reason}</>} <span className="muted small">[{q.marks}{Number(q.negativeMarks) > 0 ? ` / −${q.negativeMarks}` : ''}]</span></div>
      {c.options && <ul className="opts">{c.options.map((o: any, i: number) => <li key={i}>{typeof o === 'string' ? o : `${o.key}. ${o.text}`}</li>)}</ul>}
      {c.left && <div className="small">Match: {c.left.map((l: any) => `${l.key}. ${l.text}`).join('; ')} ↔ {c.right.map((r: any) => `${r.key}. ${r.text}`).join('; ')}</div>}
      {c.wordLimit && <div className="small muted">Word limit: {c.wordLimit}</div>}
      {q.translations && <div className="small muted">Also available in: {Object.keys(q.translations).join(', ')}</div>}
    </div>
  );
}

function AnswerLine({ a }: { a: any }) {
  const k = a.key ?? {};
  const answer = k.correct !== undefined ? (Array.isArray(k.correct) ? k.correct.join(', ') : String(k.correct))
    : k.answer !== undefined ? `${k.answer}${k.tolerance ? ` ± ${k.tolerance}` : ''} ${k.unit ?? ''}`
    : k.acceptedAnswers ? k.acceptedAnswers.join(' / ')
    : k.pairs ? Object.entries(k.pairs).map(([l, r]) => `${l}→${r}`).join(', ')
    : k.modelAnswer ? 'Model answer + rubric' : '—';
  return (
    <div>
      <b>{answer}</b> <span className="muted small">{a.questionCode} · {a.type} · {a.evaluation} · {a.marks} marks{Number(a.negativeMarks) > 0 ? `, −${a.negativeMarks}` : ''}</span>
      {a.revised && <span className="badge badge-amber" style={{ marginLeft: '.4rem' }}>revised</span>}
      {k.modelAnswer && <div className="small">{k.modelAnswer}</div>}
      {k.rubric && <ul className="small">{k.rubric.map((r: any, i: number) => <li key={i}>{r.criterion} – {r.marks}</li>)}</ul>}
    </div>
  );
}
