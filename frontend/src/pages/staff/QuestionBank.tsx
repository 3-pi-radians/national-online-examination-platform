import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api, downloadFile, fileToBase64 } from '../../api';
import { Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { TYPE_LABEL, useStaff } from '../../staff';
import { BodyEditor, BodyView, defaultBody } from './BodyEditor';
import { Tabs, useAction } from './common';

/* eslint-disable @typescript-eslint/no-explicit-any */
const TYPES = Object.keys(TYPE_LABEL);
const LANGS = ['English', 'Hindi', 'Assamese', 'Bengali', 'Gujarati', 'Kannada', 'Malayalam', 'Marathi', 'Odia', 'Punjabi', 'Tamil', 'Telugu', 'Urdu'];

export function QuestionBank() {
  const { can, me } = useStaff();
  const [scope, setScope] = useState<'mine' | 'subjects' | 'approved'>(can('QUESTION_AUTHOR') ? 'mine' : can('PAPER_ASSEMBLE') ? 'approved' : 'subjects');
  const [filter, setFilter] = useState({ subject: '', status: '', type: '', difficulty: '', q: '' });
  const [page, setPage] = useState(0);
  const query = new URLSearchParams({ scope, page: String(page), size: '15', ...Object.fromEntries(Object.entries(filter).filter(([, v]) => v)) });
  const list = useLoad(() => api.get<any>(`/api/vault/questions?${query}`), [query.toString()]);
  const tabs: ['mine' | 'subjects' | 'approved', string][] = [];
  if (can('QUESTION_AUTHOR')) tabs.push(['mine', 'My questions']);
  if (me?.subjects.length) tabs.push(['subjects', 'My subjects']);
  if (can('PAPER_ASSEMBLE')) tabs.push(['approved', 'Approved bank']);
  const set = (k: keyof typeof filter, v: string) => { setFilter({ ...filter, [k]: v }); setPage(0); };
  return (
    <>
      <div className="card-head"><div><h1>Question bank</h1><p className="muted">Questions are versioned: approved versions are never edited in place.</p></div>
        {can('QUESTION_AUTHOR') && <Link className="btn" to="/staff/questions/new">+ New question</Link>}</div>
      {tabs.length > 1 && <Tabs value={scope} onChange={(v) => { setScope(v); setPage(0); }} tabs={tabs} />}
      <div className="toolbar">
        <div className="row">
          <select aria-label="Subject" value={filter.subject} onChange={(e) => set('subject', e.target.value)} style={{ width: 'auto' }}>
            <option value="">All subjects</option>{(scope === 'approved' ? ['GA', 'CS', 'MATH', 'PHY', 'CHEM'] : me?.subjects ?? []).map((s) => <option key={s}>{s}</option>)}</select>
          {scope !== 'approved' && <select aria-label="Status" value={filter.status} onChange={(e) => set('status', e.target.value)} style={{ width: 'auto' }}>
            <option value="">Any status</option>{['DRAFT', 'SUBMITTED', 'UNDER_MODERATION', 'APPROVED', 'REJECTED', 'ARCHIVED'].map((s) => <option key={s}>{s}</option>)}</select>}
          <select aria-label="Type" value={filter.type} onChange={(e) => set('type', e.target.value)} style={{ width: 'auto' }}>
            <option value="">Any type</option>{TYPES.map((t) => <option key={t} value={t}>{TYPE_LABEL[t]}</option>)}</select>
          <select aria-label="Difficulty" value={filter.difficulty} onChange={(e) => set('difficulty', e.target.value)} style={{ width: 'auto' }}>
            <option value="">Any difficulty</option>{['EASY', 'MEDIUM', 'HARD'].map((d) => <option key={d}>{d}</option>)}</select>
        </div>
        <input className="search" type="search" placeholder="Search code, topic or text" aria-label="Search questions" value={filter.q} onChange={(e) => set('q', e.target.value)} />
      </div>
      {list.loading ? <Spinner /> : list.error ? <ErrorAlert error={list.error} /> : list.data.items.length === 0 ? <Empty title="No questions found" /> : (
        <div className="card table-wrap">
          <table><thead><tr><th>Code</th><th>Subject / topic</th><th>Type</th><th>Difficulty</th><th>Marks</th><th>Version</th><th>Status</th><th>Question</th></tr></thead>
            <tbody>{list.data.items.map((q: any) => (
              <tr key={q.id}>
                <td><Link className="mono small" to={`/staff/questions/${q.id}`}>{q.questionCode}</Link></td>
                <td>{q.subjectCode}<div className="small muted">{q.topic}</div></td>
                <td className="small">{TYPE_LABEL[q.questionType]}</td><td><Badge value={q.difficulty === 'HARD' ? 'REJECTED' : q.difficulty === 'MEDIUM' ? 'PENDING' : 'CREATED'} label={q.difficulty} /></td>
                <td>{q.marks}</td><td className="small">v{q.latestVersionNo}{q.approvedVersionNo ? ` (v${q.approvedVersionNo} approved)` : ''}</td>
                <td><Badge value={q.archived ? 'ARCHIVED' : q.latestStatus} /></td><td className="small">{q.stemPreview}</td>
              </tr>))}</tbody></table>
          <div className="row" style={{ marginTop: '.75rem' }}>
            <button className="btn btn-sm btn-secondary" disabled={page === 0} onClick={() => setPage(page - 1)}>← Previous</button>
            <span className="small muted">Page {page + 1} of {Math.max(1, Math.ceil(list.data.total / list.data.size))} · {list.data.total} questions</span>
            <button className="btn btn-sm btn-secondary" disabled={(page + 1) * list.data.size >= list.data.total} onClick={() => setPage(page + 1)}>Next →</button>
          </div>
        </div>)}
    </>
  );
}

/** Question metadata + type-specific body. Used for new questions, draft edits and new versions. */
function VersionForm({ initial, onSubmit, submitLabel, busy, withSubject }: {
  initial?: any; onSubmit: (v: any, meta: { subjectCode: string; topic: string; subtopic: string }) => void; submitLabel: string; busy: boolean; withSubject?: boolean;
}) {
  const { me } = useStaff();
  const [type, setType] = useState(initial?.questionType ?? 'SINGLE_CORRECT');
  const [body, setBody] = useState<any>(initial?.body ?? defaultBody('SINGLE_CORRECT'));
  const [meta, setMeta] = useState({ subjectCode: me?.subjects[0] ?? '', topic: '', subtopic: '' });
  const [v, setV] = useState({ difficulty: initial?.difficulty ?? 'MEDIUM', marks: String(initial?.marks ?? 2), negativeMarks: String(initial?.negativeMarks ?? 0),
    language: initial?.language ?? 'English', tags: initial?.tags ?? '', estSeconds: String(initial?.estSeconds ?? 120), evaluationMode: initial?.evaluationMode ?? '' });
  const descriptive = type === 'SHORT_ANSWER' || type === 'LONG_ANSWER';
  return (
    <form onSubmit={(e) => { e.preventDefault(); onSubmit({ questionType: type, difficulty: v.difficulty, marks: Number(v.marks), negativeMarks: Number(v.negativeMarks),
      language: v.language, tags: v.tags, estSeconds: Number(v.estSeconds), evaluationMode: v.evaluationMode || null, body },
      { ...meta, subjectCode: meta.subjectCode || me?.subjects[0] || '' }); }}>
      {withSubject && <div className="grid grid-3">
        <Field label="Subject"><select value={meta.subjectCode || me?.subjects[0] || ''} onChange={(e) => setMeta({ ...meta, subjectCode: e.target.value })}>{(me?.subjects ?? []).map((s) => <option key={s}>{s}</option>)}</select></Field>
        <Field label="Topic"><input value={meta.topic} onChange={(e) => setMeta({ ...meta, topic: e.target.value })} required /></Field>
        <Field label="Subtopic"><input value={meta.subtopic} onChange={(e) => setMeta({ ...meta, subtopic: e.target.value })} /></Field>
      </div>}
      <div className="grid grid-3">
        <Field label="Question type"><select value={type} onChange={(e) => { setType(e.target.value); setBody(defaultBody(e.target.value)); }}>
          {TYPES.map((t) => <option key={t} value={t}>{TYPE_LABEL[t]}</option>)}</select></Field>
        <Field label="Difficulty"><select value={v.difficulty} onChange={(e) => setV({ ...v, difficulty: e.target.value })}>{['EASY', 'MEDIUM', 'HARD'].map((d) => <option key={d}>{d}</option>)}</select></Field>
        <Field label="Language"><select value={v.language} onChange={(e) => setV({ ...v, language: e.target.value })}>{LANGS.map((l) => <option key={l}>{l}</option>)}</select></Field>
        <Field label="Marks"><input type="number" step="0.25" min={0.25} value={v.marks} onChange={(e) => setV({ ...v, marks: e.target.value })} /></Field>
        <Field label="Negative marks" hint={descriptive ? 'Not allowed for descriptive questions' : undefined}><input type="number" step="0.01" min={0} value={v.negativeMarks} disabled={descriptive} onChange={(e) => setV({ ...v, negativeMarks: e.target.value })} /></Field>
        <Field label="Evaluation" hint="Default depends on the type"><select value={v.evaluationMode} onChange={(e) => setV({ ...v, evaluationMode: e.target.value })}>
          <option value="">Default</option><option value="AUTO">Automatic</option><option value="MANUAL">Manual</option><option value="HYBRID">Hybrid</option></select></Field>
        <Field label="Estimated time (seconds)"><input type="number" min={10} value={v.estSeconds} onChange={(e) => setV({ ...v, estSeconds: e.target.value })} /></Field>
        <Field label="Tags"><input value={v.tags} onChange={(e) => setV({ ...v, tags: e.target.value })} /></Field>
      </div>
      <BodyEditor type={type} body={body} onChange={setBody} />
      <button className="btn" disabled={busy}>{busy ? 'Saving…' : submitLabel}</button>
    </form>
  );
}

export function QuestionNew() {
  const navigate = useNavigate();
  const a = useAction();
  return (
    <div className="card">
      <Link to="/staff/questions" className="small">← Question bank</Link>
      <h1>New question</h1>
      {a.feedback}
      <VersionForm withSubject busy={a.busy} submitLabel="Save draft" onSubmit={async (version, meta) => {
        const r = await a.run(() => api.post<any>('/api/vault/questions', { ...meta, version }));
        if (r) navigate(`/staff/questions/${r.summary.id}`);
      }} />
    </div>
  );
}

export function QuestionDetail() {
  const { id } = useParams();
  const { can } = useStaff();
  const [d, setD] = useState<any>(null);
  const [mode, setMode] = useState<'view' | 'edit' | 'revise'>('view');
  const [comment, setComment] = useState('');
  const [checklist, setChecklist] = useState<string[]>([]);
  const a = useAction();
  const load = () => api.get<any>(`/api/vault/questions/${id}`).then(setD).catch(a.setError);
  useEffect(() => { load(); }, [id]);
  if (!d) return a.error ? <ErrorAlert error={a.error} /> : <Spinner />;
  const s = d.summary;
  const latest = d.versions[d.versions.length - 1];
  const act = async (fn: () => Promise<any>, msg: string) => { const r = await a.run(fn, msg); if (r) { setD(r); setMode('view'); } };
  const inModeration = latest && (latest.status === 'SUBMITTED' || latest.status === 'UNDER_MODERATION');
  return (
    <>
      <Link to="/staff/questions" className="small">← Question bank</Link>
      <div className="card-head"><div><h1 className="mono">{s.questionCode}</h1>
        <div className="muted">{s.subjectCode} · {s.topic}{s.subtopic ? ` · ${s.subtopic}` : ''} · {TYPE_LABEL[s.questionType]} · created by {s.createdBy}</div></div>
        <div className="row"><Badge value={s.archived ? 'ARCHIVED' : s.latestStatus} />{s.approvedVersionNo && <span className="badge badge-green">v{s.approvedVersionNo} in use</span>}</div></div>
      {a.feedback}
      <div className="row" style={{ marginBottom: '1rem' }}>
        {d.canEdit && mode === 'view' && <button className="btn btn-secondary" onClick={() => setMode('edit')}>Edit draft</button>}
        {d.canSubmit && <button className="btn" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/questions/${id}/submit`), 'Submitted for moderation')}>Submit for moderation</button>}
        {d.canRevise && mode === 'view' && <button className="btn btn-secondary" onClick={() => setMode('revise')}>Create new version</button>}
        {(d.canEdit || can('QUESTION_MODERATE')) && !s.archived && <button className="btn btn-secondary" disabled={a.busy}
          onClick={() => { const r = prompt('Reason for archiving?'); if (r) act(() => api.post(`/api/vault/questions/${id}/archive`, { reason: r }), 'Archived'); }}>Archive</button>}
        {d.canEdit && <label className="btn btn-secondary btn-sm" style={{ cursor: 'pointer' }}>Attach file
          <input type="file" hidden accept=".png,.jpg,.jpeg,.svg,.pdf" onChange={async (e) => { const f = e.target.files?.[0]; if (!f) return;
            const b64 = await fileToBase64(f); act(() => api.post(`/api/vault/questions/${id}/attachments`, { fileName: f.name, contentType: f.type, base64: b64 }), 'Attachment added'); }} /></label>}
      </div>
      {mode !== 'view' && <div className="card"><h2>{mode === 'edit' ? `Edit draft v${latest.versionNo}` : 'New version (goes through moderation again)'}</h2>
        <VersionForm initial={mode === 'edit' ? latest : d.versions.find((v: any) => v.status === 'APPROVED')} busy={a.busy}
          submitLabel={mode === 'edit' ? 'Save draft' : 'Create version'} onSubmit={(version) => act(() => mode === 'edit'
            ? api.put(`/api/vault/questions/${id}/draft`, version) : api.post(`/api/vault/questions/${id}/versions`, version), 'Saved')} />
        <button className="link" onClick={() => setMode('view')}>Cancel</button></div>}

      {can('QUESTION_MODERATE') && inModeration && !d.canEdit && (
        <div className="card moderation-box">
          <h2>Moderation of v{latest.versionNo}</h2>
          {latest.status === 'SUBMITTED' ? <button className="btn" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/moderation/question-versions/${latest.id}/claim`), 'Claimed for moderation')}>Claim for moderation</button> : <>
            <div className="chip-picker">{['content', 'clarity', 'answer-key', 'options', 'difficulty', 'marks', 'translation'].map((c) => (
              <button key={c} type="button" className={`chip ${checklist.includes(c) ? 'on' : ''}`} aria-pressed={checklist.includes(c)}
                onClick={() => setChecklist(checklist.includes(c) ? checklist.filter((x) => x !== c) : [...checklist, c])}>✓ {c}</button>))}</div>
            <Field label="Comment" hint="Required to reject or request changes"><input value={comment} onChange={(e) => setComment(e.target.value)} /></Field>
            <div className="row">
              {['APPROVE', 'REQUEST_CHANGES', 'REJECT', 'COMMENT'].map((dec) => <button key={dec} disabled={a.busy}
                className={`btn ${dec === 'APPROVE' ? 'btn-success' : dec === 'REJECT' ? 'btn-danger' : 'btn-secondary'}`}
                onClick={() => act(() => api.post(`/api/vault/moderation/question-versions/${latest.id}/decision`, { decision: dec, comment, checklist }), `Recorded: ${dec}`)}>
                {dec.replace('_', ' ').toLowerCase().replace(/^./, (c) => c.toUpperCase())}</button>)}
            </div></>}
        </div>)}

      <div className="grid grid-2">
        <div>{[...d.versions].reverse().map((v: any) => (
          <div className="card" key={v.id}>
            <div className="card-head"><h3 style={{ margin: 0 }}>Version {v.versionNo}</h3><Badge value={v.status} /></div>
            <div className="small muted">{v.difficulty} · {v.marks} marks{Number(v.negativeMarks) > 0 ? ` (−${v.negativeMarks})` : ''} · {v.evaluationMode} · {v.language} · by {v.createdBy} · {fmtDate(v.createdAt)}
              {v.moderator && <> · moderator {v.moderator}</>}</div>
            <BodyView type={v.questionType} body={v.body} />
            {v.attachments.length > 0 && <div className="small">Attachments: {v.attachments.map((at: any) => <button key={at.id} className="link" onClick={() =>
              downloadFile(`/api/vault/questions/${id}/attachments/${at.id}`, at.fileName)}>{at.fileName}</button>)}</div>}
            <div className="small muted mono">hash {v.contentHash.slice(0, 16)}…</div>
          </div>))}</div>
        <div>
          <div className="card"><h3>Moderation history</h3>
            {d.moderation.length === 0 ? <p className="muted small">No decisions yet.</p> :
              <ul className="timeline">{d.moderation.map((m: any, i: number) => <li key={i}><b>{m.decision}</b> <span className="small muted">{m.actor} · {fmtDate(m.at)}</span>
                {m.comment && <div className="small">{m.comment}</div>}{m.checklist && <div className="small muted">checked: {m.checklist}</div>}</li>)}</ul>}</div>
          <div className="card"><h3>Translations</h3>
            {d.translations.length === 0 ? <p className="muted small">None.</p> :
              <table><tbody>{d.translations.map((t: any) => <tr key={t.id}><td>{t.language} r{t.revisionNo}</td><td><Badge value={t.status} /></td><td className="small">{t.translator}</td></tr>)}</tbody></table>}</div>
        </div>
      </div>
    </>
  );
}
