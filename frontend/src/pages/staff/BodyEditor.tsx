import { Field } from '../../components/ui';

/* eslint-disable @typescript-eslint/no-explicit-any */
const LETTERS = 'ABCDEFGH'.split('');
const LOWER = 'abcdefghijkl'.split('');
export const AR_OPTIONS = ['A: Both A and R are true and R is the correct explanation of A', 'B: Both A and R are true but R is not the correct explanation of A',
  'C: A is true but R is false', 'D: A is false but R is true'];

export function defaultBody(type: string): any {
  switch (type) {
    case 'SINGLE_CORRECT': return { stem: '', options: LETTERS.slice(0, 4).map((k) => ({ key: k, text: '' })), correct: 'A', explanation: '' };
    case 'MULTIPLE_CORRECT': return { stem: '', options: LETTERS.slice(0, 4).map((k) => ({ key: k, text: '' })), correct: ['A'], explanation: '' };
    case 'TRUE_FALSE': return { stem: '', correct: true, explanation: '' };
    case 'FILL_BLANK': return { stem: 'The answer is ___.', answers: [''], caseSensitive: false };
    case 'NUMERICAL': return { stem: '', answer: 0, tolerance: 0, unit: '' };
    case 'MATCHING': return { stem: 'Match the following.', left: [{ key: '1', text: '' }, { key: '2', text: '' }], right: [{ key: 'a', text: '' }, { key: 'b', text: '' }], pairs: { 1: 'a', 2: 'b' } };
    case 'ASSERTION_REASON': return { assertion: '', reason: '', correct: 'A' };
    case 'SHORT_ANSWER': return { stem: '', modelAnswer: '', rubric: [{ criterion: '', marks: 1 }], wordLimit: 150 };
    case 'LONG_ANSWER': return { stem: '', modelAnswer: '', rubric: [{ criterion: '', marks: 1 }], wordLimit: 400 };
    default: return {};
  }
}

/** Type-specific form for a question body; the server validates the same rules. */
export function BodyEditor({ type, body, onChange, lockAnswers = false }: { type: string; body: any; onChange: (b: any) => void; lockAnswers?: boolean }) {
  const set = (k: string, v: any) => onChange({ ...body, [k]: v });
  const stem = <Field label="Question text (stem)"><textarea className="plain-text" value={body.stem ?? ''} onChange={(e) => set('stem', e.target.value)} /></Field>;
  const explanation = <Field label="Explanation (optional, shown in the answer key)"><input value={body.explanation ?? ''} onChange={(e) => set('explanation', e.target.value)} /></Field>;

  if (type === 'SINGLE_CORRECT' || type === 'MULTIPLE_CORRECT') {
    const multi = type === 'MULTIPLE_CORRECT';
    const correct: string[] = multi ? body.correct ?? [] : [body.correct];
    const opts: any[] = body.options ?? [];
    const toggle = (k: string) => set('correct', multi ? (correct.includes(k) ? correct.filter((x) => x !== k) : [...correct, k]) : k);
    return (<>
      {stem}
      <div className="field-label">Options – mark the correct {multi ? 'options' : 'option'}</div>
      {opts.map((o, i) => (
        <div className="row" key={o.key} style={{ marginBottom: '.35rem', flexWrap: 'nowrap' }}>
          <input type={multi ? 'checkbox' : 'radio'} name="correct" style={{ width: 'auto' }} checked={correct.includes(o.key)} disabled={lockAnswers}
            aria-label={`Option ${o.key} is correct`} onChange={() => toggle(o.key)} />
          <b style={{ width: 18 }}>{o.key}</b>
          <input aria-label={`Option ${o.key}`} value={o.text} onChange={(e) => set('options', opts.map((x, j) => j === i ? { ...x, text: e.target.value } : x))} />
          {!lockAnswers && opts.length > 2 && <button type="button" className="btn btn-sm btn-secondary" aria-label={`Remove option ${o.key}`}
            onClick={() => { const rest = opts.filter((_, j) => j !== i).map((x, j) => ({ ...x, key: LETTERS[j] })); onChange({ ...body, options: rest, correct: multi ? [] : 'A' }); }}>✕</button>}
        </div>))}
      {!lockAnswers && opts.length < 8 && <button type="button" className="btn btn-sm btn-secondary" onClick={() => set('options', [...opts, { key: LETTERS[opts.length], text: '' }])}>+ Option</button>}
      {explanation}
    </>);
  }
  if (type === 'TRUE_FALSE') return (<>{stem}
    <Field label="Correct answer"><select value={String(body.correct)} disabled={lockAnswers} onChange={(e) => set('correct', e.target.value === 'true')}><option value="true">True</option><option value="false">False</option></select></Field>
    {explanation}</>);
  if (type === 'FILL_BLANK') return (<>{stem}
    <Field label="Accepted answers" hint="Comma separated; mark the blank in the stem with ___"><input value={(body.answers ?? []).join(', ')} onChange={(e) => set('answers', e.target.value.split(',').map((x) => x.trim()))} /></Field>
    <label className="check"><input type="checkbox" checked={!!body.caseSensitive} onChange={(e) => set('caseSensitive', e.target.checked)} /><span>Case sensitive</span></label></>);
  if (type === 'NUMERICAL') return (<>{stem}
    <div className="grid grid-3">
      <Field label="Answer"><input type="number" step="any" value={body.answer} disabled={lockAnswers} onChange={(e) => set('answer', Number(e.target.value))} /></Field>
      <Field label="Tolerance (±)"><input type="number" step="any" min={0} value={body.tolerance ?? 0} disabled={lockAnswers} onChange={(e) => set('tolerance', Number(e.target.value))} /></Field>
      <Field label="Unit"><input value={body.unit ?? ''} onChange={(e) => set('unit', e.target.value)} /></Field>
    </div></>);
  if (type === 'MATCHING') {
    const left: any[] = body.left ?? [], right: any[] = body.right ?? [];
    return (<>{stem}
      <div className="grid grid-2">
        <div><div className="field-label">Column I</div>{left.map((l, i) => (
          <div className="row" key={l.key} style={{ flexWrap: 'nowrap', marginBottom: '.35rem' }}><b>{l.key}</b>
            <input aria-label={`Left ${l.key}`} value={l.text} onChange={(e) => set('left', left.map((x, j) => j === i ? { ...x, text: e.target.value } : x))} />
            <select aria-label={`Match for ${l.key}`} style={{ width: 80 }} value={body.pairs?.[l.key] ?? ''} disabled={lockAnswers}
              onChange={(e) => set('pairs', { ...body.pairs, [l.key]: e.target.value })}>{right.map((r) => <option key={r.key}>{r.key}</option>)}</select></div>))}
          {!lockAnswers && <button type="button" className="btn btn-sm btn-secondary" onClick={() => onChange({ ...body, left: [...left, { key: String(left.length + 1), text: '' }], pairs: { ...body.pairs, [String(left.length + 1)]: right[0]?.key } })}>+ Item</button>}</div>
        <div><div className="field-label">Column II</div>{right.map((r, i) => (
          <div className="row" key={r.key} style={{ flexWrap: 'nowrap', marginBottom: '.35rem' }}><b>{r.key}</b>
            <input aria-label={`Right ${r.key}`} value={r.text} onChange={(e) => set('right', right.map((x, j) => j === i ? { ...x, text: e.target.value } : x))} /></div>))}
          {!lockAnswers && <button type="button" className="btn btn-sm btn-secondary" onClick={() => set('right', [...right, { key: LOWER[right.length], text: '' }])}>+ Item</button>}</div>
      </div></>);
  }
  if (type === 'ASSERTION_REASON') return (<>
    <Field label="Assertion (A)"><textarea className="plain-text" value={body.assertion ?? ''} onChange={(e) => set('assertion', e.target.value)} /></Field>
    <Field label="Reason (R)"><textarea className="plain-text" value={body.reason ?? ''} onChange={(e) => set('reason', e.target.value)} /></Field>
    <Field label="Correct option"><select value={body.correct} disabled={lockAnswers} onChange={(e) => set('correct', e.target.value)}>{AR_OPTIONS.map((o) => <option key={o} value={o[0]}>{o}</option>)}</select></Field></>);
  if (type === 'SHORT_ANSWER' || type === 'LONG_ANSWER') {
    const rubric: any[] = body.rubric ?? [];
    return (<>{stem}
      <Field label="Model answer"><textarea className="plain-text" value={body.modelAnswer ?? ''} onChange={(e) => set('modelAnswer', e.target.value)} /></Field>
      <div className="field-label">Evaluation rubric – marks must add up to the question's marks</div>
      {rubric.map((r, i) => (
        <div className="row" key={i} style={{ flexWrap: 'nowrap', marginBottom: '.35rem' }}>
          <input aria-label={`Criterion ${i + 1}`} placeholder="Criterion" value={r.criterion} onChange={(e) => set('rubric', rubric.map((x, j) => j === i ? { ...x, criterion: e.target.value } : x))} />
          <input aria-label={`Criterion ${i + 1} marks`} type="number" step="0.5" min={0.5} style={{ width: 90 }} value={r.marks} onChange={(e) => set('rubric', rubric.map((x, j) => j === i ? { ...x, marks: Number(e.target.value) } : x))} />
          {rubric.length > 1 && <button type="button" className="btn btn-sm btn-secondary" aria-label="Remove criterion" onClick={() => set('rubric', rubric.filter((_, j) => j !== i))}>✕</button>}
        </div>))}
      <button type="button" className="btn btn-sm btn-secondary" onClick={() => set('rubric', [...rubric, { criterion: '', marks: 1 }])}>+ Criterion</button>
      <Field label="Word limit"><input type="number" min={10} value={body.wordLimit ?? 150} onChange={(e) => set('wordLimit', Number(e.target.value))} style={{ width: 140 }} /></Field></>);
  }
  return null;
}

/** Read-only rendering of a question body with its answer. */
export function BodyView({ type, body }: { type: string; body: any }) {
  if (!body) return null;
  return (
    <div className="qbody">
      {body.stem && <p>{body.stem}</p>}
      {body.assertion && <p><b>A:</b> {body.assertion}<br /><b>R:</b> {body.reason}</p>}
      {body.options && <ul className="opts">{body.options.map((o: any) => {
        const ok = Array.isArray(body.correct) ? body.correct.includes(o.key) : body.correct === o.key;
        return <li key={o.key} className={ok ? 'opt-correct' : ''}>{o.key}. {o.text}{ok ? ' ✓' : ''}</li>;
      })}</ul>}
      {type === 'ASSERTION_REASON' && <p className="small">Correct: <b>{AR_OPTIONS.find((o) => o[0] === body.correct)}</b></p>}
      {type === 'TRUE_FALSE' && <p className="small">Correct: <b>{String(body.correct)}</b></p>}
      {type === 'FILL_BLANK' && <p className="small">Accepted: <b>{(body.answers ?? []).join(' / ')}</b></p>}
      {type === 'NUMERICAL' && <p className="small">Answer: <b>{body.answer}{body.tolerance ? ` ± ${body.tolerance}` : ''} {body.unit}</b></p>}
      {body.pairs && <p className="small">Pairs: <b>{Object.entries(body.pairs).map(([l, r]) => `${l}→${r}`).join(', ')}</b> — {(body.left ?? []).map((l: any) => `${l.key}. ${l.text}`).join('; ')} | {(body.right ?? []).map((r: any) => `${r.key}. ${r.text}`).join('; ')}</p>}
      {body.modelAnswer && <div className="small"><b>Model answer:</b> {body.modelAnswer}<ul>{(body.rubric ?? []).map((r: any, i: number) => <li key={i}>{r.criterion} – {r.marks}</li>)}</ul></div>}
      {body.explanation && <p className="small muted">Explanation: {body.explanation}</p>}
    </div>
  );
}
