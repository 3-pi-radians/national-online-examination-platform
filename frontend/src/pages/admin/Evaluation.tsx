import { useEffect, useState } from 'react';
import { api, downloadFile } from '../../api';
import { useAuth } from '../../auth';
import { Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { useAction } from '../staff/common';

/* eslint-disable @typescript-eslint/no-explicit-any */

type Tab = 'overview' | 'mine' | 'moderation' | 'sheets' | 'keys' | 'results' | 'grievances' | 'team';
const SHEET_LABEL: Record<string, string> = { AWAITING_KEY: 'awaiting key', AWAITING_EVALUATION: 'evaluation pending', EVALUATED: 'evaluated', INVALID: 'invalid' };
const tone = (s: string) => ({ EVALUATED: 'APPROVED', AWAITING_EVALUATION: 'PENDING', AWAITING_KEY: 'DRAFT', INVALID: 'FAILED', FINAL: 'APPROVED', PROVISIONAL: 'PENDING',
  RECEIVED: 'DRAFT', SUPERSEDED: 'CLOSED', PUBLISHED: 'APPROVED', APPROVED: 'ACTIVE', DRAFT: 'DRAFT', DISCARDED: 'CLOSED', ACCEPTED: 'APPROVED', REJECTED: 'REJECTED',
  RECOMMENDED_ACCEPT: 'PENDING', RECOMMENDED_REJECT: 'PENDING', ASSIGNED: 'ACTIVE', SUBMITTED: 'PENDING', UNDER_REVIEW: 'PENDING', INFO_REQUIRED: 'PENDING',
  RESOLVED: 'APPROVED' } as Record<string, string>)[s] ?? s;
const human = (s?: string | null) => (s ?? '').replace(/_/g, ' ').toLowerCase();
const show = (v: any) => (v == null ? '—' : typeof v === 'object' ? JSON.stringify(v) : String(v));

/** SA4 console: evaluation, moderation, answer keys and challenges, results, grievances and the team. Tabs follow the user's roles. */
export function Evaluation() {
  const { can } = useAuth();
  const tabs: [Tab, string, boolean][] = [
    ['overview', 'Overview', can('EVAL_MANAGE') || can('RESULT_VIEW')],
    ['mine', 'My evaluations', can('EVAL_MARK')],
    ['moderation', 'Moderation', can('EVAL_MODERATE')],
    ['sheets', 'Answer sheets', can('EVAL_MANAGE')],
    ['keys', 'Answer keys & challenges', can('EVAL_MANAGE') || can('CHALLENGE_REVIEW')],
    ['results', 'Results', can('EVAL_MANAGE') || can('RESULT_PUBLISH') || can('RESULT_VIEW')],
    ['grievances', 'Grievances', can('GRIEVANCE_HANDLE')],
    ['team', 'Team', can('EVAL_MANAGE')],
  ];
  const visible = tabs.filter((t) => t[2]);
  const [tab, setTab] = useState<Tab>(visible[0]?.[0] ?? 'overview');
  if (!visible.length) return <Empty title="No evaluation access">Ask a system administrator for an evaluation role.</Empty>;
  return (
    <>
      <h1>Evaluation and results</h1>
      <p className="muted">Answer sheets arrive from exam delivery; answer keys from the paper vault. Evaluate, settle challenges, publish results and resolve grievances.</p>
      <div className="segmented tabs-row" role="tablist">{visible.map(([k, l]) => <button key={k} role="tab" aria-selected={tab === k} className={tab === k ? 'on' : ''} onClick={() => setTab(k)}>{l}</button>)}</div>
      {tab === 'overview' && <Overview />}
      {tab === 'mine' && <MyEvaluations />}
      {tab === 'moderation' && <Moderation />}
      {tab === 'sheets' && <Sheets />}
      {tab === 'keys' && <Keys />}
      {tab === 'results' && <Results />}
      {tab === 'grievances' && <Grievances />}
      {tab === 'team' && <Team />}
    </>
  );
}

function ExamPicker({ value, onChange }: { value: string; onChange: (v: string) => void }) {
  const exams = useLoad(() => api.get<string[]>('/api/admin/eval/exams'));
  useEffect(() => { if (!value && exams.data?.length) onChange(exams.data[exams.data.length - 1]); }, [exams.data]); // eslint-disable-line react-hooks/exhaustive-deps
  return <label className="ops-pick" style={{ maxWidth: 360 }}><span>Examination</span>
    <select value={value} onChange={(e) => onChange(e.target.value)} aria-label="Examination">
      {!exams.data?.length && <option value="">No answer sheets received yet</option>}
      {(exams.data ?? []).map((x) => <option key={x}>{x}</option>)}</select></label>;
}

// ------------------------------------------------------------------ overview
function Overview() {
  const d = useLoad(() => api.get<any>('/api/admin/eval/dashboard'));
  const reports = useLoad(() => Promise.all([api.get<any[]>('/api/admin/eval/reports/workload'), api.get<any>('/api/admin/eval/reports/challenges'), api.get<any>('/api/admin/eval/reports/grievances')]));
  if (d.loading) return <Spinner />;
  if (d.error) return <ErrorAlert error={d.error} />;
  const x = d.data;
  const tiles: [string, any, string][] = [['Answer sheets received', x.sheetsReceived, `${x.examinations} examination(s)`], ['Pending evaluation', x.pendingEvaluation, `${x.awaitingKey} awaiting key · ${x.awaitingModeration} awaiting moderation`],
    ['Evaluated', x.evaluated, `${x.invalid} invalid`], ['Challenges pending', x.pendingChallenges, 'awaiting review or decision'], ['Results awaiting publication', x.resultsAwaitingPublication, 'draft or approved'],
    ['Grievances', x.grievances, `${x.pendingGrievances} open`]];
  return <>
    <div className="grid grid-3">{tiles.map(([l, v, s]) => <div className="card" key={l} style={{ margin: 0 }}><div className="stat-label">{l}</div><div className="stat">{v}</div><div className="small muted">{s}</div></div>)}</div>
    <h2>By examination</h2>
    {!x.exams.length ? <Empty title="No answer sheets received yet" /> : <div className="card table-wrap"><table><thead><tr><th>Exam</th><th>Sheets</th><th>Status</th><th>Published result</th></tr></thead>
      <tbody>{x.exams.map((e: any) => <tr key={e.examCode}><td className="mono"><b>{e.examCode}</b></td><td>{e.sheets}</td>
        <td className="small">{Object.entries(e.byStatus).map(([k, v]) => `${v} ${SHEET_LABEL[k] ?? human(k)}`).join(' · ')}</td><td>{e.published ? `v${e.published}` : <span className="muted">—</span>}</td></tr>)}</tbody></table></div>}
    {reports.data && <div className="grid grid-3" style={{ marginTop: '1rem' }}>
      <div className="card" style={{ margin: 0 }}><h3>Evaluator workload</h3>{!reports.data[0].length ? <p className="small muted">No assignments yet.</p> :
        <table><tbody>{reports.data[0].map((w: any) => <tr key={w.evaluator}><td className="small"><b>{w.evaluator}</b></td><td className="small">{w.pending} pending · {w.submitted} submitted · {w.final} final</td></tr>)}</tbody></table>}</div>
      <div className="card" style={{ margin: 0 }}><h3>Answer-key challenges</h3><p className="small">{reports.data[1].total} total</p>
        <div className="small muted">{Object.entries(reports.data[1].byStatus).map(([k, v]) => `${v} ${human(k)}`).join(' · ') || '—'}</div></div>
      <div className="card" style={{ margin: 0 }}><h3>Grievances</h3><p className="small">{reports.data[2].total} total{reports.data[2].averageResolutionMinutes != null && ` · resolved in ~${reports.data[2].averageResolutionMinutes} min`}</p>
        <div className="small muted">{Object.entries(reports.data[2].byStatus).map(([k, v]) => `${v} ${human(k)}`).join(' · ') || '—'}</div></div>
    </div>}
  </>;
}

// ------------------------------------------------------------------ evaluator
function MyEvaluations() {
  const list = useLoad(() => api.get<any[]>('/api/admin/eval/my/assignments'));
  const dash = useLoad(() => api.get<any>('/api/admin/eval/dashboard'));
  const [open, setOpen] = useState<number | null>(null);
  if (open != null) return <MarkSheet id={open} onBack={() => { setOpen(null); list.reload(); dash.reload(); }} />;
  if (list.loading) return <Spinner />;
  const e = dash.data?.evaluator;
  return <>
    {e && <div className="stat-row">
      <div className="stat-tile"><span className="stat-num">{e.assigned}</span><span className="stat-txt">Assigned</span></div>
      <div className="stat-tile tone-amber"><span className="stat-num">{e.pending}</span><span className="stat-txt">To evaluate</span></div>
      <div className="stat-tile tone-blue"><span className="stat-num">{e.submitted}</span><span className="stat-txt">Awaiting moderation</span></div>
      <div className="stat-tile tone-green"><span className="stat-num">{e.completed}</span><span className="stat-txt">Completed{e.nextDeadline ? ` · next deadline ${fmtDate(e.nextDeadline)}` : ''}</span></div></div>}
    {!list.data?.length ? <Empty title="Nothing assigned to you yet" /> : <div className="card table-wrap"><table><thead><tr><th>Answer sheet</th><th>Exam</th><th>Answers</th><th>Status</th><th>Deadline</th><th /></tr></thead>
      <tbody>{list.data.map((a: any) => <tr key={a.id}><td className="mono">{a.sheetRef}</td><td className="mono small">{a.examCode}</td><td className="small">{a.marked} of {a.items} marked</td>
        <td><Badge value={tone(a.status)} label={human(a.status)} /></td><td className="small">{fmtDate(a.deadline)}</td>
        <td className="actions-cell"><button className="btn btn-sm" onClick={() => setOpen(a.id)}>{a.status === 'ASSIGNED' ? 'Evaluate' : 'View'}</button></td></tr>)}</tbody></table></div>}
  </>;
}

function MarkSheet({ id, onBack, moderate }: { id: number; onBack: () => void; moderate?: boolean }) {
  const [a, setA] = useState<any>(null);
  const [marks, setMarks] = useState<Record<number, { marks: string; comment: string; reason?: string }>>({});
  const act = useAction();
  useEffect(() => {
    api.get<any>(`/api/admin/eval/assignments/${id}`).then((x) => {
      setA(x);
      const m: any = {};
      x.detail.forEach((i: any) => { m[i.itemId] = { marks: i.marks ?? '', comment: i.comment ?? '', reason: '' }; });
      setMarks(m);
    }).catch(act.setError);
  }, [id]); // eslint-disable-line react-hooks/exhaustive-deps
  if (!a) return act.error ? <ErrorAlert error={act.error} /> : <Spinner />;
  const editable = !moderate && a.status === 'ASSIGNED';
  const payload = () => a.detail.map((i: any) => ({ itemId: i.itemId, marks: marks[i.itemId].marks === '' ? null : Number(marks[i.itemId].marks), comment: marks[i.itemId].comment }));
  const save = async (submit: boolean) => { const r = await act.run(() => api.put<any>(`/api/admin/eval/assignments/${id}`, { marks: payload(), submit }), submit ? 'Submitted for moderation' : 'Saved'); if (r) { setA(r); if (submit) onBack(); } };
  const doModerate = async () => {
    const revisions = a.detail.filter((i: any) => String(marks[i.itemId].marks) !== String(i.marks)).map((i: any) => ({ itemId: i.itemId, marks: Number(marks[i.itemId].marks), reason: marks[i.itemId].reason }));
    const r = await act.run(() => api.post<any>(`/api/admin/eval/assignments/${id}/moderate`, { revisions }), revisions.length ? `Finalised with ${revisions.length} revision(s)` : 'Approved and finalised');
    if (r) onBack();
  };
  const total = a.detail.reduce((s: number, i: any) => s + (Number(marks[i.itemId]?.marks) || 0), 0);
  const max = a.detail.reduce((s: number, i: any) => s + Number(i.maxMarks), 0);
  return <>
    <button className="link small" onClick={onBack}>← Back</button>
    <div className="card-head"><div><h2 style={{ marginTop: '.5rem' }}>Answer sheet <span className="mono">{a.sheetRef}</span></h2>
      <div className="small muted">{a.examCode} · candidate identity hidden · evaluator {a.evaluator}</div></div><Badge value={tone(a.status)} label={human(a.status)} /></div>
    {act.feedback}
    {a.detail.map((i: any) => <div className="card eval-item" key={i.itemId}>
      <div className="card-head"><b>Question {i.questionKey} <span className="muted small">· {human(i.type)} · max {i.maxMarks}</span></b></div>
      {i.question?.stem && <p className="q-stem">{i.question.stem}</p>}
      <div className="eval-grid">
        <div><div className="field-label">Candidate's answer</div><div className="answer-box">{show(i.answer)}</div></div>
        <div><div className="field-label">Model answer</div><div className="answer-box model">{show(i.modelAnswer)}</div>
          {i.rubric && <><div className="field-label" style={{ marginTop: '.5rem' }}>Rubric</div><div className="small">{show(i.rubric)}</div></>}</div>
      </div>
      <div className="eval-marks">
        <label className="field-label">Marks<div className="unit-input"><input type="number" min={0} max={i.maxMarks} step={0.25} disabled={!editable && !moderate}
          value={marks[i.itemId].marks} onChange={(e) => setMarks({ ...marks, [i.itemId]: { ...marks[i.itemId], marks: e.target.value } })} /><span>/ {i.maxMarks}</span></div></label>
        {!moderate ? <label className="field-label" style={{ flex: 1 }}>Remarks<input disabled={!editable} value={marks[i.itemId].comment} onChange={(e) => setMarks({ ...marks, [i.itemId]: { ...marks[i.itemId], comment: e.target.value } })} /></label>
          : <>{i.comment && <div className="small muted" style={{ flex: 1 }}>Evaluator: “{i.comment}”</div>}
            {String(marks[i.itemId].marks) !== String(i.marks) && <label className="field-label" style={{ flex: 1 }}>Reason for change<input value={marks[i.itemId].reason} onChange={(e) => setMarks({ ...marks, [i.itemId]: { ...marks[i.itemId], reason: e.target.value } })} /></label>}</>}
      </div>
    </div>)}
    <div className="save-bar"><span className="small">Descriptive total <b>{total}</b> / {max}</span>
      {editable && <><button className="btn btn-secondary" disabled={act.busy} onClick={() => save(false)}>Save draft</button><button className="btn" disabled={act.busy} onClick={() => save(true)}>Submit evaluation</button></>}
      {moderate && a.status === 'SUBMITTED' && <button className="btn btn-success" disabled={act.busy} onClick={doModerate}>Approve and finalise</button>}</div>
  </>;
}

// ------------------------------------------------------------------ moderation
function Moderation() {
  const q = useLoad(() => api.get<any[]>('/api/admin/eval/moderation'));
  const [open, setOpen] = useState<number | null>(null);
  const [rev, setRev] = useState({ sheetRef: '', questionKey: '', marks: '', reason: '', grievanceRef: '' });
  const act = useAction();
  if (open != null) return <MarkSheet id={open} moderate onBack={() => { setOpen(null); q.reload(); }} />;
  return <>
    <h2>Submitted evaluations</h2>
    <p className="small muted">Approve marks as submitted, or change them with a reason. The original and revised marks are both kept.</p>
    {q.loading ? <Spinner /> : !q.data?.length ? <Empty title="Nothing waiting for moderation" /> : <div className="card table-wrap"><table><thead><tr><th>Answer sheet</th><th>Exam</th><th>Evaluator</th><th>Submitted</th><th /></tr></thead>
      <tbody>{q.data.map((a: any) => <tr key={a.id}><td className="mono">{a.sheetRef}</td><td className="mono small">{a.examCode}</td><td className="small">{a.evaluator}</td><td className="small">{fmtDate(a.submittedAt)}</td>
        <td className="actions-cell"><button className="btn btn-sm" onClick={() => setOpen(a.id)}>Review</button></td></tr>)}</tbody></table></div>}
    <h2>Revise finalised marks</h2>
    <div className="card"><p className="small muted" style={{ marginTop: 0 }}>For re-evaluation after a grievance or an error found later. Give the grievance reference when the change resolves one; the published result then needs a revised version.</p>
      {act.feedback}
      <div className="grid grid-3">
        <Field label="Answer sheet"><input value={rev.sheetRef} placeholder="SHT-…" onChange={(e) => setRev({ ...rev, sheetRef: e.target.value.trim() })} /></Field>
        <Field label="Question"><input value={rev.questionKey} placeholder="e.g. B-1" onChange={(e) => setRev({ ...rev, questionKey: e.target.value.trim() })} /></Field>
        <Field label="New marks"><input type="number" step={0.25} value={rev.marks} onChange={(e) => setRev({ ...rev, marks: e.target.value })} /></Field>
      </div>
      <div className="grid grid-2">
        <Field label="Reason"><input value={rev.reason} onChange={(e) => setRev({ ...rev, reason: e.target.value })} /></Field>
        <Field label="Grievance reference (optional)"><input value={rev.grievanceRef} placeholder="GRV-…" onChange={(e) => setRev({ ...rev, grievanceRef: e.target.value.trim() })} /></Field>
      </div>
      <button className="btn" disabled={act.busy || !rev.sheetRef || !rev.questionKey || rev.marks === '' || !rev.reason.trim()} onClick={async () => {
        const r = await act.run(() => api.post(`/api/admin/eval/sheets/${rev.sheetRef}/revise`, { ...rev, marks: Number(rev.marks) }), 'Marks revised and recorded');
        if (r) setRev({ sheetRef: '', questionKey: '', marks: '', reason: '', grievanceRef: '' });
      }}>Revise marks</button></div>
  </>;
}

// ------------------------------------------------------------------ sheets and assignment
function Sheets() {
  const [exam, setExam] = useState('');
  const sheets = useLoad(() => (exam ? api.get<any[]>(`/api/admin/eval/exams/${exam}/sheets`) : Promise.resolve([])), [exam]);
  const evs = useLoad(() => (exam ? api.get<any[]>(`/api/admin/eval/exams/${exam}/evaluators`) : Promise.resolve([])), [exam]);
  const [detail, setDetail] = useState<any>(null);
  const act = useAction();
  return <>
    <div className="toolbar"><ExamPicker value={exam} onChange={setExam} />
      {exam && <button className="btn btn-secondary" disabled={act.busy} onClick={async () => { const r = await act.run(() => api.post<any>(`/api/admin/eval/exams/${exam}/auto-assign`), 'Assigned'); if (r) { act.setMsg(`Assigned: ${Object.entries(r).map(([k, v]) => `${v} to ${k}`).join(', ') || 'nothing left to assign'}`); sheets.reload(); } }}>Auto-assign to evaluators</button>}</div>
    {act.feedback}
    {sheets.loading ? <Spinner /> : !sheets.data?.length ? <Empty title="No answer sheets for this examination" /> : <div className="card table-wrap"><table><thead><tr><th>Sheet</th><th>Shift · centre</th><th>Status</th><th>Objective</th><th>Descriptive</th><th>Total</th><th>Evaluator</th></tr></thead>
      <tbody>{sheets.data.map((s: any) => <tr key={s.sheetRef}>
        <td><button className="link mono" onClick={async () => setDetail(await api.get<any>(`/api/admin/eval/sheets/${s.sheetRef}`))}>{s.sheetRef}</button><div className="small muted mono">{s.neid}</div></td>
        <td className="small">{s.shift} · {s.centre}</td>
        <td><Badge value={tone(s.status)} label={SHEET_LABEL[s.status] ?? human(s.status)} />{s.problem && <div className="small error-text">{s.problem}</div>}</td>
        <td>{show(s.objective)}</td><td>{show(s.manual)}</td><td><b>{show(s.raw)}</b>{s.max != null && <span className="muted small"> / {s.max}</span>}</td>
        <td className="small">{s.status === 'AWAITING_EVALUATION' ? <select aria-label="Evaluator" value="" onChange={async (e) => { if (await act.run(() => api.post(`/api/admin/eval/sheets/${s.sheetRef}/assign`, { evaluator: e.target.value }), `Assigned ${s.sheetRef} to ${e.target.value}`)) sheets.reload(); }}>
          <option value="">{s.evaluator ?? 'Assign…'}</option>{(evs.data ?? []).map((v: any) => <option key={v.username} value={v.username}>{v.username} – {v.fullName}</option>)}</select> : (s.evaluator ?? '—')}</td></tr>)}</tbody></table></div>}
    {detail && <div className="modal-backdrop" onClick={() => setDetail(null)}><div className="modal card wide-modal" onClick={(e) => e.stopPropagation()}>
      <div className="card-head"><h2 style={{ margin: 0 }}>Sheet <span className="mono">{detail.sheetRef}</span></h2><button className="btn btn-secondary btn-sm" onClick={() => setDetail(null)}>Close</button></div>
      <p className="small muted">{detail.paper} · received {fmtDate(detail.receivedAt)} · SHA-256 {String(detail.sha256).slice(0, 16)}…</p>
      <table><thead><tr><th>Q</th><th>Type</th><th>Answer</th><th>Outcome</th><th>Marks</th></tr></thead><tbody>{detail.items.map((i: any) => <tr key={i.questionKey}>
        <td className="mono small">{i.questionKey}</td><td className="small">{human(i.type)}</td><td className="small clamp1" style={{ maxWidth: 260 }}>{show(i.answer)}</td>
        <td><Badge value={i.outcome === 'CORRECT' || i.outcome === 'MARKED' || i.outcome === 'BONUS' ? 'APPROVED' : i.outcome === 'WRONG' ? 'REJECTED' : 'DRAFT'} label={human(i.outcome)} /></td>
        <td className="small">{show(i.awarded)} / {i.max}</td></tr>)}</tbody></table>
      {detail.history.length > 0 && <><h3>Marks history</h3><table><tbody>{detail.history.map((h: any, k: number) => <tr key={k}><td className="small nowrap">{fmtDate(h.at)}</td><td className="mono small">{h.questionKey}</td>
        <td className="small">{human(h.kind)}</td><td className="small">{show(h.from)} → <b>{show(h.to)}</b></td><td className="small">{h.reason} <span className="muted">· {h.actor}</span></td></tr>)}</tbody></table></>}
    </div></div>}
  </>;
}

// ------------------------------------------------------------------ answer keys and challenges
function Keys() {
  const { can } = useAuth();
  const [exam, setExam] = useState('');
  const keys = useLoad(() => (exam ? api.get<any[]>(`/api/admin/eval/keys?exam=${exam}`) : Promise.resolve([])), [exam]);
  const chs = useLoad(() => api.get<any[]>(`/api/admin/eval/challenges${exam ? `?exam=${exam}` : ''}`), [exam]);
  const experts = useLoad(() => (can('EVAL_MANAGE') ? api.get<any[]>('/api/admin/eval/experts') : Promise.resolve([])));
  const [deadline, setDeadline] = useState('');
  const [decide, setDecide] = useState<any>(null);
  const act = useAction();
  const reload = () => { keys.reload(); chs.reload(); };
  return <>
    <div className="toolbar"><ExamPicker value={exam} onChange={setExam} />
      {can('EVAL_MANAGE') && exam.startsWith('DRILL') && <button className="btn btn-secondary btn-sm" disabled={act.busy} onClick={async () => { if (await act.run(() => api.post(`/api/admin/eval/dev/export-key?exam=${exam}`), 'Answer key exported from the paper vault')) reload(); }}>Fetch drill answer key from vault (dev)</button>}</div>
    {act.feedback}
    <h2>Answer-key versions</h2>
    {keys.loading ? <Spinner /> : !keys.data?.length ? <Empty title="No answer key received for this examination">The paper vault exports it after the examination.</Empty> :
      <div className="card table-wrap"><table><thead><tr><th>Key</th><th>Paper · set</th><th>Status</th><th>Challenges</th><th>Notes</th><th /></tr></thead>
        <tbody>{keys.data.map((k: any) => <tr key={k.keyRef}><td className="mono small">{k.keyRef}<div className="muted">v{k.versionNo} · {human(k.source)}</div></td><td className="small">{k.paperRef} v{k.paperVersion} · set {k.setLabel}<div className="muted">{k.sheets} sheet(s)</div></td>
          <td><Badge value={tone(k.status)} label={human(k.status)} />{k.challengeDeadline && <div className="small muted">challenges until {fmtDate(k.challengeDeadline)}</div>}</td>
          <td className="small">{k.challenges} ({k.undecided} open)</td><td className="small clamp1" style={{ maxWidth: 260 }} title={k.notes}>{k.notes}</td>
          <td className="nowrap actions-cell">{can('EVAL_MANAGE') && k.status === 'RECEIVED' && <span className="row" style={{ justifyContent: 'flex-end' }}>
            <input type="datetime-local" aria-label="Challenge deadline" value={deadline} onChange={(e) => setDeadline(e.target.value)} style={{ width: '13rem' }} />
            <button className="btn btn-sm" disabled={!deadline} onClick={async () => { if (await act.run(() => api.post(`/api/admin/eval/keys/${k.keyRef}/provisional`, { deadline: new Date(deadline).toISOString() }), 'Provisional key published')) reload(); }}>Publish provisional</button></span>}
            {can('EVAL_MANAGE') && ['RECEIVED', 'PROVISIONAL'].includes(k.status) && <button className="btn btn-sm btn-success" style={{ marginLeft: '.35rem' }} onClick={async () => { if (await act.run(() => api.post(`/api/admin/eval/keys/${k.keyRef}/final`, {}), 'Final key published; scores recalculated')) reload(); }}>Publish final</button>}</td></tr>)}</tbody></table></div>}
    <h2>Challenges</h2>
    {chs.loading ? <Spinner /> : !chs.data?.length ? <Empty title="No challenges" /> : <div className="card table-wrap"><table><thead><tr><th>Challenge</th><th>Question</th><th>Explanation</th><th>Status</th><th /></tr></thead>
      <tbody>{chs.data.map((c: any) => <tr key={c.challengeRef}><td className="mono small">{c.challengeRef}<div className="muted">{c.neid} · {fmtDate(c.createdAt)}</div></td><td className="mono">{c.questionKey}</td>
        <td className="small" style={{ maxWidth: 340 }}>{c.explanation}{c.docName && <div><button className="link small" onClick={() => downloadFile(`/api/admin/eval/challenges/${c.challengeRef}/document`, c.docName)}>{c.docName}</button></div>}
          {c.expertReason && <div className="muted">Expert: {c.expertReason}{c.proposedKey && ` · proposed ${JSON.stringify(c.proposedKey)}`}</div>}{c.decisionReason && <div className="muted">Decision: {c.decisionReason}</div>}</td>
        <td><Badge value={tone(c.status)} label={human(c.status)} />{c.expert && <div className="small muted">{c.expert}</div>}</td>
        <td className="nowrap actions-cell">
          {can('EVAL_MANAGE') && ['SUBMITTED', 'ASSIGNED'].includes(c.status) && <select aria-label="Assign expert" value="" onChange={async (e) => { if (await act.run(() => api.post(`/api/admin/eval/challenges/${c.challengeRef}/assign`, { expert: e.target.value }), 'Assigned')) reload(); }}>
            <option value="">{c.expert ? 'Reassign…' : 'Assign expert…'}</option>{(experts.data ?? []).map((x: any) => <option key={x.username} value={x.username}>{x.username}</option>)}</select>}
          {can('CHALLENGE_REVIEW') && c.status === 'ASSIGNED' && <button className="btn btn-sm" onClick={() => setDecide({ c, mode: 'recommend', accept: true, reason: '', key: '', bonus: false })}>Review</button>}
          {can('EVAL_MANAGE') && c.status.startsWith('RECOMMENDED') && <button className="btn btn-sm" onClick={() => setDecide({ c, mode: 'decide', accept: c.status === 'RECOMMENDED_ACCEPT', reason: '', key: '', bonus: false })}>Decide</button>}</td></tr>)}</tbody></table></div>}
    {decide && <div className="modal-backdrop" onClick={() => setDecide(null)}><div className="modal card" onClick={(e) => e.stopPropagation()}>
      <h2>{decide.mode === 'recommend' ? 'Expert review' : 'Final decision'} · {decide.c.questionKey}</h2>
      <p className="small">{decide.c.explanation}</p>
      {decide.mode === 'decide' && <p className="small muted">Expert recommends <b>{decide.c.status === 'RECOMMENDED_ACCEPT' ? 'accepting' : 'rejecting'}</b>: {decide.c.expertReason}</p>}
      <div className="segmented" style={{ marginBottom: '.75rem' }}><button className={decide.accept ? 'on' : ''} onClick={() => setDecide({ ...decide, accept: true })}>Accept</button><button className={!decide.accept ? 'on' : ''} onClick={() => setDecide({ ...decide, accept: false })}>Reject</button></div>
      {decide.accept && decide.mode === 'recommend' && <>
        <label className="confirm-line"><input type="checkbox" checked={decide.bonus} onChange={(e) => setDecide({ ...decide, bonus: e.target.checked })} /><span>Drop the question – full marks to every candidate</span></label>
        {!decide.bonus && <Field label="Corrected key (JSON)" hint='e.g. {"correct":["A","B"]} or {"answer":15,"tolerance":0.5}'><input value={decide.key} onChange={(e) => setDecide({ ...decide, key: e.target.value })} /></Field>}</>}
      <Field label="Reason"><input value={decide.reason} onChange={(e) => setDecide({ ...decide, reason: e.target.value })} /></Field>
      <div className="checkin-actions"><button className="btn btn-secondary" onClick={() => setDecide(null)}>Cancel</button>
        <button className="btn" disabled={!decide.reason.trim()} onClick={async () => {
          let key: any = null;
          if (decide.accept && decide.mode === 'recommend') { try { key = decide.bonus ? { bonus: true } : JSON.parse(decide.key); } catch { act.setError(new Error('The corrected key is not valid JSON')); return; } }
          if (await act.run(() => api.post(`/api/admin/eval/challenges/${decide.c.challengeRef}/${decide.mode}`, { accept: decide.accept, reason: decide.reason, correctedKey: key }), 'Saved')) { setDecide(null); reload(); }
        }}>Save</button></div>
    </div></div>}
  </>;
}

// ------------------------------------------------------------------ results
function Results() {
  const { can } = useAuth();
  const [exam, setExam] = useState('');
  const cfg = useLoad(() => (exam ? api.get<any>(`/api/admin/eval/exams/${exam}/config`) : Promise.resolve(null)), [exam]);
  const ready = useLoad(() => (exam ? api.get<any>(`/api/admin/eval/exams/${exam}/readiness`) : Promise.resolve(null)), [exam]);
  const versions = useLoad(() => (exam ? api.get<any[]>(`/api/admin/eval/exams/${exam}/results`) : Promise.resolve([])), [exam]);
  const [form, setForm] = useState<any>(null);
  const [view, setView] = useState<any>(null);
  const [cat, setCat] = useState('');
  const [entries, setEntries] = useState<any[] | null>(null);
  const [note, setNote] = useState('');
  const act = useAction();
  useEffect(() => { if (cfg.data) setForm({ ...cfg.data, cutoffs: cfg.data.cutoffs.map((c: any) => ({ ...c })) }); }, [cfg.data]);
  useEffect(() => { if (view) api.get<any[]>(`/api/admin/eval/results/${view.id}/entries${cat ? `?category=${cat}` : ''}`).then(setEntries); }, [view, cat]);
  const reload = () => { ready.reload(); versions.reload(); };
  return <>
    <div className="toolbar"><ExamPicker value={exam} onChange={(v) => { setExam(v); setView(null); setEntries(null); }} /></div>
    {act.feedback}
    {form && <div className="card"><div className="card-head"><h2 style={{ margin: 0 }}>Rules for {exam}</h2>
      {can('EVAL_MANAGE') && <button className="btn btn-secondary btn-sm" disabled={act.busy} onClick={async () => { if (await act.run(() => api.put(`/api/admin/eval/exams/${exam}/config`, { moderationRequired: form.moderationRequired, normalisationMethod: form.normalisationMethod, tieBreak: form.tieBreak, cutoffs: form.cutoffs.filter((c: any) => c.category && c.minMarks !== ''), challengeFeePaise: form.challengeFeePaise }), 'Rules saved')) { cfg.reload(); ready.reload(); } }}>Save rules</button>}</div>
      <div className="grid grid-3">
        <Field label="Normalisation"><select value={form.normalisationMethod} disabled={!can('EVAL_MANAGE')} onChange={(e) => setForm({ ...form, normalisationMethod: e.target.value })}>{form.methods.map((m: string) => <option key={m} value={m}>{human(m)}</option>)}</select></Field>
        <Field label="Tie-break order" hint="Applied in order after normalised marks"><div className="chip-picker">{form.tieBreakOptions.map((t: string) => { const i = form.tieBreak.indexOf(t); return <button type="button" key={t} disabled={!can('EVAL_MANAGE')} className={`chip ${i >= 0 ? 'on' : ''}`} onClick={() => setForm({ ...form, tieBreak: i >= 0 ? form.tieBreak.filter((x: string) => x !== t) : [...form.tieBreak, t] })}>{i >= 0 ? `${i + 1}. ` : ''}{human(t)}</button>; })}</div></Field>
        <Field label="Evaluation"><label className="confirm-line"><input type="checkbox" checked={form.moderationRequired} disabled={!can('EVAL_MANAGE')} onChange={(e) => setForm({ ...form, moderationRequired: e.target.checked })} /><span>Moderate every descriptive evaluation</span></label></Field>
      </div>
      <div className="field-label">Cutoffs</div>
      <p className="small muted" style={{ marginTop: 0 }}>A total-marks cutoff for GEN is required; other categories without their own cutoff use GEN's. Section cutoffs apply to raw section marks{!(form.sections ?? []).length ? ' (sections appear once the answer key arrives)' : ''}.</p>
      <table><thead><tr><th>Category</th><th>Applies to</th><th>Minimum marks</th><th /></tr></thead><tbody>{form.cutoffs.map((c: any, i: number) => <tr key={i}>
        <td><input value={c.category} aria-label="Category" disabled={!can('EVAL_MANAGE')} onChange={(e) => { const cs = [...form.cutoffs]; cs[i] = { ...c, category: e.target.value.toUpperCase() }; setForm({ ...form, cutoffs: cs }); }} style={{ width: '7rem' }} /></td>
        <td><select value={c.sectionCode || '*'} aria-label="Applies to" disabled={!can('EVAL_MANAGE')} style={{ width: '16rem' }} onChange={(e) => { const cs = [...form.cutoffs]; cs[i] = { ...c, sectionCode: e.target.value }; setForm({ ...form, cutoffs: cs }); }}>
          <option value="*">Total marks</option>
          {(form.sections ?? []).map((sec: any) => <option key={sec.code} value={sec.code}>Section {sec.code} – {sec.title}</option>)}
          {c.sectionCode && c.sectionCode !== '*' && !(form.sections ?? []).some((sec: any) => sec.code === c.sectionCode) && <option value={c.sectionCode}>Section {c.sectionCode} (unknown)</option>}</select></td>
        <td><input type="number" step={0.25} value={c.minMarks} aria-label="Minimum marks" disabled={!can('EVAL_MANAGE')} onChange={(e) => { const cs = [...form.cutoffs]; cs[i] = { ...c, minMarks: e.target.value }; setForm({ ...form, cutoffs: cs }); }} style={{ width: '7rem' }} /></td>
        <td>{can('EVAL_MANAGE') && <button className="link small" onClick={() => setForm({ ...form, cutoffs: form.cutoffs.filter((_: any, j: number) => j !== i) })}>Remove</button>}</td></tr>)}</tbody></table>
      {can('EVAL_MANAGE') && <button className="link small" onClick={() => setForm({ ...form, cutoffs: [...form.cutoffs, { category: form.cutoffs.length ? '' : 'GEN', sectionCode: '*', minMarks: '' }] })}>+ Add cutoff</button>}
    </div>}
    {ready.data && <div className={`card ${ready.data.ready ? '' : 'warn-card'}`}><div className="card-head"><h2 style={{ margin: 0 }}>Readiness</h2>
      {can('EVAL_MANAGE') && <div className="row"><input placeholder="Note (required for a revision)" value={note} onChange={(e) => setNote(e.target.value)} style={{ width: '18rem' }} />
        <button className="btn" disabled={!ready.data.ready || act.busy} onClick={async () => { const r = await act.run(() => api.post<any>(`/api/admin/eval/exams/${exam}/results`, { note }), 'Draft result generated'); if (r) { reload(); setView(r); } }}>Generate result</button></div>}</div>
      <p className="small">{ready.data.evaluated} of {ready.data.sheets} sheets evaluated{ready.data.invalid ? ` · ${ready.data.invalid} invalid (excluded)` : ''}.</p>
      {ready.data.problems.length > 0 && <ul className="small">{ready.data.problems.map((p: string) => <li key={p}>{p}</li>)}</ul>}</div>}
    {!!versions.data?.length && <><h2>Result versions</h2><div className="card table-wrap"><table><thead><tr><th>Version</th><th>Status</th><th>Summary</th><th>Trail</th><th /></tr></thead>
      <tbody>{versions.data.map((v: any) => <tr key={v.id}><td><b>v{v.versionNo}</b><div className="small muted">{human(v.method)}</div></td>
        <td><Badge value={tone(v.status)} label={human(v.status)} />{v.stale && <div className="small error-text">marks changed since</div>}</td>
        <td className="small">{v.summary.candidates} candidates · {v.summary.qualified} qualified · top {v.summary.topScore}{v.note && <div className="muted">{v.note}</div>}</td>
        <td className="small">generated {v.generatedBy} {fmtDate(v.generatedAt)}{v.approvedBy && <div>approved {v.approvedBy}</div>}{v.publishedBy && <div>published {v.publishedBy} {fmtDate(v.publishedAt)}</div>}</td>
        <td className="nowrap actions-cell"><button className="btn btn-sm btn-secondary" onClick={() => setView(v)}>Merit list</button>
          {can('RESULT_PUBLISH') && v.status === 'DRAFT' && <button className="btn btn-sm" onClick={async () => { if (await act.run(() => api.post(`/api/admin/eval/results/${v.id}/approve`, {}), 'Approved')) versions.reload(); }}>Approve</button>}
          {can('RESULT_PUBLISH') && v.status === 'APPROVED' && <button className="btn btn-sm btn-success" onClick={async () => { if (await act.run(() => api.post(`/api/admin/eval/results/${v.id}/publish`, { note }), 'Published to candidates')) versions.reload(); }}>Publish</button>}</td></tr>)}</tbody></table></div></>}
    {view && <><div className="section-head"><h2>Merit list · v{view.versionNo}</h2>
      <div className="row"><select aria-label="Category" value={cat} onChange={(e) => setCat(e.target.value)}><option value="">All categories</option>{Object.keys(view.summary.byCategory ?? {}).map((c) => <option key={c}>{c}</option>)}</select>
        <button className="btn btn-secondary btn-sm" onClick={() => downloadFile(`/api/admin/eval/results/${view.id}/merit.csv${cat ? `?category=${cat}` : ''}`, `merit-${exam}-v${view.versionNo}${cat ? `-${cat}` : ''}.csv`)}>Export CSV</button></div></div>
      {!entries ? <Spinner /> : <div className="card table-wrap"><table><thead><tr><th>Rank</th><th>Candidate</th><th>Category</th><th>Shift</th><th>Raw</th><th>Normalised</th><th>Qualified</th></tr></thead>
        <tbody>{entries.map((e: any) => <tr key={e.neid}><td><b>{cat ? e.categoryRank : e.overallRank}</b>{!cat && <div className="small muted">{e.category} #{e.categoryRank}</div>}</td>
          <td>{e.candidateName}<div className="small muted mono">{e.neid}</div></td><td>{e.category}</td><td className="small">{e.shiftCode}</td><td>{e.rawTotal} / {e.maxTotal}</td><td>{e.normalised}</td>
          <td>{e.qualified ? <Badge value="APPROVED" label="qualified" /> : <><Badge value="REJECTED" label="not qualified" /><div className="small muted">{e.qualifyNote}</div></>}</td></tr>)}</tbody></table></div>}</>}
  </>;
}

// ------------------------------------------------------------------ grievances
function Grievances() {
  const { can } = useAuth();
  const [status, setStatus] = useState('');
  const [q, setQ] = useState('');
  const list = useLoad(() => api.get<any[]>('/api/admin/eval/grievances'));
  const officers = useLoad(() => (can('EVAL_MANAGE') ? api.get<any[]>('/api/admin/eval/grievance-officers') : Promise.resolve([])));
  const [open, setOpen] = useState<any>(null);
  const [text, setText] = useState('');
  const [outcome, setOutcome] = useState('NO_CHANGE');
  const act = useAction();
  const run = async (action: string, msg: string) => { const r = await act.run(() => api.post<any>(`/api/admin/eval/grievances/${open.grievanceRef}/act`, { action, text, outcome }), msg); if (r) { setOpen(r); setText(''); list.reload(); } };
  return <>
    <div className="toolbar">
      <div className="filter-pills" role="tablist" aria-label="Filter by status">{['', 'SUBMITTED', 'UNDER_REVIEW', 'INFO_REQUIRED', 'RESOLVED', 'REJECTED'].map((st) => {
        const n = (list.data ?? []).filter((g: any) => !st || g.status === st).length;
        return <button key={st} role="tab" aria-selected={status === st} className={status === st ? 'on' : ''} onClick={() => setStatus(st)}>{st ? human(st) : 'all'}<span>{n}</span></button>;
      })}</div>
      <input className="search" type="search" placeholder="Search reference, exam or text" aria-label="Search grievances" value={q} onChange={(e) => setQ(e.target.value)} />
    </div>
    {act.feedback}
    {(() => {
      const rows = (list.data ?? []).filter((g: any) => (!status || g.status === status) && (!q || `${g.grievanceRef} ${g.examCode} ${g.description} ${g.category}`.toLowerCase().includes(q.toLowerCase())));
      if (list.loading) return <Spinner />;
      if (!rows.length) return <Empty title={list.data?.length ? 'No grievances match' : 'No grievances yet'}>{list.data?.length ? 'Try another status or search.' : 'Grievances raised by candidates appear here.'}</Empty>;
      return <div className="griev-layout">
        <div className="card griev-list">{rows.map((g: any) => <button key={g.grievanceRef} className={`griev-row ${open?.grievanceRef === g.grievanceRef ? 'on' : ''}`} onClick={() => setOpen(g)}>
          <span className="griev-row-top"><b className="mono small">{g.grievanceRef}</b><Badge value={tone(g.status)} label={human(g.status)} /></span>
          <span className="small">{human(g.category)} · {g.examCode}</span>
          <span className="small muted">{g.assignedTo ?? 'unassigned'} · {fmtDate(g.updatedAt)}</span></button>)}</div>
        <div>{!open ? <div className="card griev-placeholder"><p className="muted small" style={{ margin: 0 }}>Select a grievance on the left to review it.</p></div> : <div className="card">
        <div className="card-head"><h2 style={{ margin: 0 }}>{open.grievanceRef}</h2><Badge value={tone(open.status)} label={human(open.status)} /></div>
        <p className="small muted">{human(open.category)} · {open.examCode} · candidate {open.neid}</p>
        <p>{open.description}</p>
        {open.docName && <button className="link small" onClick={() => downloadFile(`/api/admin/eval/grievances/${open.grievanceRef}/document`, open.docName)}>{open.docName}</button>}
        {can('EVAL_MANAGE') && !['RESOLVED', 'REJECTED'].includes(open.status) && <Field label="Assigned official"><select value={open.assignedTo ?? ''} onChange={async (e) => { const r = await act.run(() => api.post<any>(`/api/admin/eval/grievances/${open.grievanceRef}/assign`, { officer: e.target.value }), 'Assigned'); if (r) { setOpen(r); list.reload(); } }}>
          <option value="">Unassigned</option>{(officers.data ?? []).map((o: any) => <option key={o.username} value={o.username}>{o.username} – {o.fullName}</option>)}</select></Field>}
        <h3>History</h3>
        <ul className="timeline">{open.history.map((h: any, i: number) => <li key={i} className={h.internal ? 'internal' : ''}><span className="small muted">{fmtDate(h.at)} · {h.actor}{h.internal ? ' · internal' : ''}</span><div className="small"><b>{human(h.action)}</b>{h.note && ` – ${h.note}`}</div></li>)}</ul>
        {open.resolution && <p className="small"><b>Resolution:</b> {open.resolution} ({human(open.outcome)})</p>}
        {!['RESOLVED', 'REJECTED'].includes(open.status) && <>
          <Field label="Text"><textarea rows={3} value={text} onChange={(e) => setText(e.target.value)} placeholder="Remark, question for the candidate, or the resolution" /></Field>
          <div className="row" style={{ flexWrap: 'wrap', gap: '.5rem' }}>
            <button className="btn btn-secondary btn-sm" disabled={!text.trim()} onClick={() => run('REMARK', 'Internal remark added')}>Internal remark</button>
            <button className="btn btn-secondary btn-sm" disabled={!text.trim() || open.status === 'SUBMITTED'} onClick={() => run('REQUEST_INFO', 'Information requested')}>Request information</button>
            <select aria-label="Outcome" value={outcome} onChange={(e) => setOutcome(e.target.value)} style={{ width: 'auto' }}><option value="NO_CHANGE">No change</option><option value="MARKS_REVISED">Marks revised</option><option value="DETAILS_CORRECTED">Details corrected</option></select>
            <button className="btn btn-success btn-sm" disabled={!text.trim() || open.status === 'SUBMITTED'} onClick={() => run('RESOLVE', 'Resolved')}>Resolve</button>
            <button className="btn btn-danger btn-sm" disabled={!text.trim() || open.status === 'SUBMITTED'} onClick={() => run('REJECT', 'Rejected')}>Reject</button></div>
          <p className="small muted">To resolve with revised marks, a moderator first revises the sheet under Moderation, quoting {open.grievanceRef}.</p></>}
      </div>}</div>
      </div>;
    })()}
  </>;
}

// ------------------------------------------------------------------ team
function Team() {
  const { session } = useAuth();
  const t = useLoad(() => api.get<any>('/api/admin/eval/team'));
  const [f, setF] = useState({ username: '', fullName: '', password: '', role: 'EVALUATOR', scopes: '*' });
  const act = useAction();
  const sys = session?.permissions.includes('STAFF_MANAGE');
  if (t.loading) return <Spinner />;
  return <>
    {act.feedback}
    <div className="card table-wrap"><table><thead><tr><th>Account</th><th>Roles</th><th>Examinations</th><th>Status</th>{sys && <th />}</tr></thead>
      <tbody>{t.data.members.map((m: any) => <tr key={m.username}><td><b>{m.username}</b><div className="small muted">{m.fullName}</div></td><td className="small">{m.roles.map(human).join(', ')}</td>
        <td className="small mono">{m.scopes.join(', ') || '—'}</td><td><Badge value={m.active ? 'ACTIVE' : 'CLOSED'} label={m.active ? 'active' : 'disabled'} /></td>
        {sys && <td className="actions-cell nowrap"><button className="link small" onClick={async () => { const s = window.prompt('Examination codes (comma separated, * for all)', m.scopes.join(',')); if (s != null && await act.run(() => api.put(`/api/admin/eval/team/${m.username}`, { scopes: s.split(',').map((x) => x.trim().toUpperCase()).filter(Boolean) }), 'Scopes updated')) t.reload(); }}>Scopes</button>
          <button className="link small" style={{ marginLeft: '.75rem' }} onClick={async () => { if (await act.run(() => api.put(`/api/admin/eval/team/${m.username}`, { active: !m.active }), m.active ? 'Disabled' : 'Enabled')) t.reload(); }}>{m.active ? 'Disable' : 'Enable'}</button></td>}</tr>)}</tbody></table></div>
    {sys ? <div className="card"><h2>Add a team member</h2>
      <div className="grid grid-3">
        <Field label="Username"><input value={f.username} onChange={(e) => setF({ ...f, username: e.target.value.toLowerCase() })} /></Field>
        <Field label="Full name"><input value={f.fullName} onChange={(e) => setF({ ...f, fullName: e.target.value })} /></Field>
        <Field label="Initial password" hint="10+ characters, capital, digit, symbol"><input type="password" value={f.password} onChange={(e) => setF({ ...f, password: e.target.value })} /></Field>
        <Field label="Role"><select value={f.role} onChange={(e) => setF({ ...f, role: e.target.value })}>{t.data.roles.map((r: string) => <option key={r} value={r}>{human(r)}</option>)}</select></Field>
        <Field label="Examinations" hint="Comma separated codes, * for all"><input value={f.scopes} onChange={(e) => setF({ ...f, scopes: e.target.value.toUpperCase() })} /></Field>
      </div>
      <button className="btn" disabled={act.busy || !f.username || !f.fullName || !f.password} onClick={async () => { if (await act.run(() => api.post('/api/admin/eval/team', { ...f, scopes: f.scopes.split(',').map((x) => x.trim()).filter(Boolean) }), `Created ${f.username}`)) { setF({ username: '', fullName: '', password: '', role: 'EVALUATOR', scopes: '*' }); t.reload(); } }}>Create account</button></div>
      : <p className="small muted">Only a system administrator can add accounts or change roles.</p>}
  </>;
}
