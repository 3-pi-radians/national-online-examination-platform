import { useState } from 'react';
import { api, downloadFile, fileToBase64 } from '../api';
import { Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../components/ui';
import { useAction } from './staff/common';

/* eslint-disable @typescript-eslint/no-explicit-any */

const human = (s?: string | null) => (s ?? '').replace(/_/g, ' ').toLowerCase();
const show = (v: any) => (v == null ? '—' : Array.isArray(v) ? v.join(', ') : typeof v === 'object' ? Object.entries(v).map(([k, x]) => `${k}→${x}`).join(', ') : String(v));
const keyText = (k: any) => {
  if (!k) return '—';
  if (k.bonus) return 'Dropped – full marks to all';
  if (k.correct !== undefined) return show(k.correct);
  if (k.answer !== undefined) return `${k.answer}${k.tolerance ? ` (±${k.tolerance})` : ''}`;
  if (k.acceptedAnswers) return k.acceptedAnswers.join(' / ');
  if (k.pairs) return show(k.pairs);
  if (k.modelAnswer) return 'Evaluated by subject experts';
  return show(k);
};

/** Candidate: scorecards, answer keys with challenges, and grievances. */
export function MyResults() {
  const [tab, setTab] = useState<'results' | 'keys' | 'grievances'>('results');
  return (
    <>
      <h1>Results and grievances</h1>
      <p className="muted">Results appear here once published. You can challenge the provisional answer key while the window is open, and raise a grievance about an examination you took.</p>
      <div className="segmented tabs-row" role="tablist">
        {([['results', 'Results'], ['keys', 'Answer keys & challenges'], ['grievances', 'Grievances']] as const).map(([k, l]) =>
          <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? 'on' : ''} onClick={() => setTab(k)}>{l}</button>)}
      </div>
      {tab === 'results' && <Results />}
      {tab === 'keys' && <Keys />}
      {tab === 'grievances' && <Grievances />}
    </>
  );
}

function Results() {
  const r = useLoad(() => api.get<any[]>('/api/candidates/me/eval/results'));
  if (r.loading) return <Spinner />;
  if (r.error) return <ErrorAlert error={r.error} />;
  if (!r.data?.length) return <Empty title="No results published yet">You will be notified when your result is published.</Empty>;
  return <div className="app-list">{r.data.map((x: any) => {
    const e = x.entry;
    return <div key={x.examCode} className="card result-card">
      <div className="app-card-top"><div><div className="small muted">{x.examCode} · published {fmtDate(x.publishedAt)}{x.versionNo > 1 && ` · revised (v${x.versionNo})`}</div>
        <h3>{e.qualified ? 'Qualified' : 'Not qualified'}</h3></div><Badge value={e.qualified ? 'APPROVED' : 'REJECTED'} label={e.qualified ? 'qualified' : 'not qualified'} /></div>
      <div className="result-figures">
        <div><span className="lbl">Total marks</span><b>{e.rawTotal}</b><span className="small muted"> / {e.maxTotal}</span></div>
        {x.method !== 'NONE' && <div><span className="lbl">Normalised ({human(x.method)})</span><b>{e.normalised}</b></div>}
        <div><span className="lbl">Rank</span><b>{e.overallRank}</b><span className="small muted"> of {x.candidates}</span></div>
        <div><span className="lbl">{e.category} rank</span><b>{e.categoryRank}</b></div>
      </div>
      <div className="small">{Object.entries(e.sections ?? {}).map(([k, v]: any) => <span key={k} className="sec-chip">Section {k}: <b>{v.marks}</b> / {v.max}</span>)}</div>
      {!e.qualified && <p className="small muted">{e.qualifyNote}</p>}
      <div className="app-card-foot"><span /><button className="btn btn-sm" onClick={() => downloadFile(`/api/candidates/me/eval/results/${x.examCode}/scorecard.pdf`, `scorecard-${x.examCode}.pdf`)}>Download scorecard (PDF)</button></div>
    </div>;
  })}</div>;
}

function Keys() {
  const keys = useLoad(() => api.get<any[]>('/api/candidates/me/eval/keys'));
  const mine = useLoad(() => api.get<any[]>('/api/candidates/me/eval/challenges'));
  const [form, setForm] = useState<any>(null);
  const act = useAction();
  if (keys.loading) return <Spinner />;
  const challenged = new Set((mine.data ?? []).map((c: any) => `${c.keyRef}|${c.questionKey}`));
  return <>
    {act.feedback}
    {!keys.data?.length ? <Empty title="No answer key published yet" /> : keys.data.map((k: any) => <div key={k.keyRef} className="card">
      <div className="card-head"><div><h2 style={{ margin: 0 }}>{k.examCode} · {k.status === 'FINAL' ? 'final' : 'provisional'} answer key</h2>
        <div className="small muted">{k.challengeOpen ? `Challenges open until ${fmtDate(k.challengeDeadline)}${k.challengeFeePaise ? ` · fee ₹${k.challengeFeePaise / 100} per question` : ' · no fee'}` : k.status === 'FINAL' ? 'Final – all scores use this key' : 'Challenge window closed'}</div></div>
        <Badge value={k.status === 'FINAL' ? 'APPROVED' : 'PENDING'} label={k.status.toLowerCase()} /></div>
      <div className="table-wrap"><table><thead><tr><th>Q</th><th>Question</th><th>Key</th><th>Your answer</th><th /></tr></thead>
        <tbody>{k.questions.map((q: any) => <tr key={q.question.questionKey}><td className="mono small">{q.question.questionKey}</td>
          <td className="small" style={{ maxWidth: 360 }}>{q.question.question?.stem ?? q.question.question?.assertion ?? human(q.question.type)}<div className="muted">{q.question.marks} marks{Number(q.question.negativeMarks) > 0 && ` · −${q.question.negativeMarks}`}</div></td>
          <td className="small"><b>{keyText(q.question.key)}</b></td><td className="small">{show(q.yourAnswer)}</td>
          <td>{k.challengeOpen && q.question.evaluation !== 'MANUAL' && (challenged.has(`${k.keyRef}|${q.question.questionKey}`)
            ? <span className="small muted">challenged</span> : <button className="link small" onClick={() => setForm({ keyRef: k.keyRef, questionKey: q.question.questionKey, explanation: '', file: null })}>Challenge</button>)}</td></tr>)}</tbody></table></div>
    </div>)}
    {!!mine.data?.length && <><h2>My challenges</h2><div className="card table-wrap"><table><thead><tr><th>Challenge</th><th>Question</th><th>Status</th><th>Decision</th></tr></thead>
      <tbody>{mine.data.map((c: any) => <tr key={c.challengeRef}><td className="mono small">{c.challengeRef}<div className="muted">{fmtDate(c.createdAt)}</div></td><td className="mono">{c.questionKey}</td>
        <td><Badge value={c.status === 'ACCEPTED' ? 'APPROVED' : c.status === 'REJECTED' ? 'REJECTED' : 'PENDING'} label={human(c.status)} /></td><td className="small">{c.decisionReason ?? '—'}</td></tr>)}</tbody></table></div></>}
    {form && <div className="modal-backdrop" onClick={() => setForm(null)}><div className="modal card" onClick={(e) => e.stopPropagation()}>
      <h2>Challenge question {form.questionKey}</h2>
      <Field label="Why is the key wrong?" hint="20–2000 characters; cite your source"><textarea rows={4} value={form.explanation} onChange={(e) => setForm({ ...form, explanation: e.target.value })} /></Field>
      <Field label="Supporting document (optional)" hint="PDF, PNG or JPEG up to 2 MB"><input type="file" accept="application/pdf,image/png,image/jpeg" onChange={(e) => setForm({ ...form, file: e.target.files?.[0] ?? null })} /></Field>
      <div className="checkin-actions"><button className="btn btn-secondary" onClick={() => setForm(null)}>Cancel</button>
        <button className="btn" disabled={act.busy || form.explanation.trim().length < 20} onClick={async () => {
          const doc = form.file ? { docName: form.file.name, docType: form.file.type, docBase64: await fileToBase64(form.file) } : {};
          if (await act.run(() => api.post('/api/candidates/me/eval/challenges', { keyRef: form.keyRef, questionKey: form.questionKey, explanation: form.explanation, ...doc }), 'Challenge submitted')) { setForm(null); mine.reload(); }
        }}>Submit challenge</button></div>
    </div></div>}
  </>;
}

function Grievances() {
  const list = useLoad(() => api.get<any[]>('/api/candidates/me/eval/grievances'));
  const meta = useLoad(() => api.get<any>('/api/candidates/me/eval/overview'));
  const [f, setF] = useState<any>({ examCode: '', category: 'INCORRECT_MARKS', description: '', file: null });
  const [reply, setReply] = useState<Record<string, string>>({});
  const act = useAction();
  if (list.loading || meta.loading) return <Spinner />;
  const exams: string[] = meta.data?.exams ?? [];
  return <>
    {act.feedback}
    {exams.length > 0 ? <div className="card"><h2 style={{ marginTop: 0 }}>Raise a grievance</h2>
      <div className="grid grid-3">
        <Field label="Examination"><select value={f.examCode || exams[0]} onChange={(e) => setF({ ...f, examCode: e.target.value })}>{exams.map((x) => <option key={x}>{x}</option>)}</select></Field>
        <Field label="Category"><select value={f.category} onChange={(e) => setF({ ...f, category: e.target.value })}>{(meta.data?.grievanceCategories ?? []).map((c: string) => <option key={c} value={c}>{human(c)}</option>)}</select></Field>
        <Field label="Supporting document (optional)"><input type="file" accept="application/pdf,image/png,image/jpeg" onChange={(e) => setF({ ...f, file: e.target.files?.[0] ?? null })} /></Field>
      </div>
      <Field label="Describe the issue" hint="20–2000 characters"><textarea rows={3} value={f.description} onChange={(e) => setF({ ...f, description: e.target.value })} /></Field>
      <button className="btn" disabled={act.busy || f.description.trim().length < 20} onClick={async () => {
        const doc = f.file ? { docName: f.file.name, docType: f.file.type, docBase64: await fileToBase64(f.file) } : {};
        const r = await act.run(() => api.post<any>('/api/candidates/me/eval/grievances', { examCode: f.examCode || exams[0], category: f.category, description: f.description, ...doc }), 'Grievance submitted');
        if (r) { act.setMsg(`Grievance submitted – reference ${r.grievanceRef}`); setF({ examCode: '', category: 'INCORRECT_MARKS', description: '', file: null }); list.reload(); }
      }}>Submit grievance</button></div> : <p className="muted small">You can raise a grievance after taking an examination.</p>}
    <h2>My grievances</h2>
    {!list.data?.length ? <Empty title="No grievances raised" /> : list.data.map((g: any) => <div key={g.grievanceRef} className="card">
      <div className="card-head"><div><b className="mono">{g.grievanceRef}</b> <span className="small muted">· {human(g.category)} · {g.examCode}</span></div>
        <Badge value={g.status === 'RESOLVED' ? 'APPROVED' : g.status === 'REJECTED' ? 'REJECTED' : 'PENDING'} label={human(g.status)} /></div>
      <p className="small">{g.description}</p>
      <ul className="timeline">{g.history.map((h: any, i: number) => <li key={i}><span className="small muted">{fmtDate(h.at)} · {h.actor}</span><div className="small"><b>{human(h.action)}</b>{h.note && ` – ${h.note}`}</div></li>)}</ul>
      {g.resolution && <p className="small"><b>Response:</b> {g.resolution}</p>}
      {g.status === 'INFO_REQUIRED' && <div className="scan-row"><input placeholder="Your reply" value={reply[g.grievanceRef] ?? ''} onChange={(e) => setReply({ ...reply, [g.grievanceRef]: e.target.value })} />
        <button className="btn" disabled={!reply[g.grievanceRef]?.trim()} onClick={async () => { if (await act.run(() => api.post(`/api/candidates/me/eval/grievances/${g.grievanceRef}/reply`, { message: reply[g.grievanceRef] }), 'Reply sent')) { setReply({ ...reply, [g.grievanceRef]: '' }); list.reload(); } }}>Send reply</button></div>}
    </div>)}
  </>;
}
