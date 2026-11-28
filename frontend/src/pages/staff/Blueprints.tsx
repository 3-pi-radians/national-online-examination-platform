import { useState } from 'react';
import { api } from '../../api';
import { Alert, Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { TYPE_LABEL } from '../../staff';
import { useAction } from './common';

/* eslint-disable @typescript-eslint/no-explicit-any */
const TYPES = Object.keys(TYPE_LABEL);
interface Sec { code: string; title: string; instructions: string; subjectCode: string; questionTypes: string[]; count: number; attempt: string;
  marksPerQuestion: number; negativeMarks: number; easy: string; medium: string; hard: string; topics: { name: string; count: string }[] }

const blankSection = (i: number): Sec => ({ code: String.fromCharCode(65 + i), title: '', instructions: '', subjectCode: 'GA', questionTypes: ['SINGLE_CORRECT'],
  count: 5, attempt: '', marksPerQuestion: 1, negativeMarks: 0, easy: '', medium: '', hard: '', topics: [] });

function toSpec(f: any, secs: Sec[]) {
  return {
    instructions: f.instructions, durationMinutes: Number(f.durationMinutes), totalMarks: Number(f.totalMarks), sets: Number(f.sets), allowRepeatAcrossSets: f.allowRepeat,
    sections: secs.map((s) => {
      const difficulty: Record<string, number> = {};
      if (s.easy !== '' || s.medium !== '' || s.hard !== '') { difficulty.EASY = Number(s.easy || 0); difficulty.MEDIUM = Number(s.medium || 0); difficulty.HARD = Number(s.hard || 0); }
      const topics: Record<string, number> = {};
      s.topics.filter((t) => t.name.trim()).forEach((t) => { topics[t.name.trim()] = Math.max(1, Math.round(Number(t.count) || 1)); });
      return { code: s.code, title: s.title, instructions: s.instructions, subjectCode: s.subjectCode, questionTypes: s.questionTypes, count: Number(s.count),
        attempt: s.attempt === '' ? null : Number(s.attempt), marksPerQuestion: Number(s.marksPerQuestion), negativeMarks: Number(s.negativeMarks), difficulty, topics };
    }),
  };
}

function fromSpec(spec: any): { f: any; secs: Sec[] } {
  return {
    f: { instructions: spec.instructions ?? '', durationMinutes: spec.durationMinutes, totalMarks: spec.totalMarks, sets: spec.sets, allowRepeat: !!spec.allowRepeatAcrossSets },
    secs: (spec.sections ?? []).map((s: any) => ({ code: s.code, title: s.title, instructions: s.instructions ?? '', subjectCode: s.subjectCode, questionTypes: s.questionTypes,
      count: s.count, attempt: s.attempt ?? '', marksPerQuestion: s.marksPerQuestion, negativeMarks: s.negativeMarks ?? 0,
      easy: s.difficulty?.EASY ?? '', medium: s.difficulty?.MEDIUM ?? '', hard: s.difficulty?.HARD ?? '',
      topics: Object.entries(s.topics ?? {}).map(([k, v]) => ({ name: k, count: String(v) })) })),
  };
}

export function Blueprints() {
  const list = useLoad(() => api.get<any[]>('/api/vault/blueprints'));
  const exams = useLoad(() => api.get<any[]>('/api/vault/exams'));
  const [editing, setEditing] = useState<{ blueprint?: any; spec?: any } | null>(null);
  const [coverage, setCoverage] = useState<Record<number, any[]>>({});
  const a = useAction();
  if (list.loading || exams.loading) return <Spinner />;
  return (
    <>
      <div className="card-head"><div><h1>Blueprints</h1><p className="muted">Each change is a new immutable version, validated on save. Papers keep the version they were generated from.</p></div>
        <button className="btn" onClick={() => setEditing({})}>+ New blueprint</button></div>
      {a.feedback}
      <ErrorAlert error={list.error} />
      {editing && <BlueprintEditor exams={exams.data ?? []} existing={editing.blueprint} spec={editing.spec}
        onDone={() => { setEditing(null); list.reload(); }} />}
      {(list.data ?? []).length === 0 ? <Empty title="No blueprints yet" /> : list.data!.map((b) => {
        const latest = b.versions[b.versions.length - 1];
        return (
          <div className="card" key={b.id}>
            <div className="card-head"><div><b>{b.name}</b><div className="small muted">{b.template ? 'Reusable template' : `${b.examCode} · paper ${b.paperCode}`} · {b.versions.length} version(s)</div></div>
              <div className="row">
                <button className="btn btn-sm btn-secondary" onClick={() => setEditing({ blueprint: b, spec: latest.spec })}>New version</button>
                {b.template && <button className="btn btn-sm btn-secondary" onClick={async () => {
                  const examCode = prompt('Exam code for this blueprint (e.g. GATE-27)'); if (!examCode) return;
                  const paperCode = prompt('Paper code (e.g. CS)'); if (!paperCode) return;
                  const r = await a.run(() => api.post(`/api/vault/blueprints/${b.id}/instantiate`, { examCode, paperCode }), 'Blueprint created from template');
                  if (r) list.reload(); }}>Use for an exam</button>}
              </div></div>
            <table><thead><tr><th>Version</th><th>Sections</th><th>Marks</th><th>Duration</th><th>Sets</th><th>Validation</th><th /></tr></thead>
              <tbody>{[...b.versions].reverse().map((v: any) => (
                <tr key={v.id}><td>v{v.versionNo}<div className="small muted">{fmtDate(v.createdAt)}</div></td>
                  <td className="small">{v.spec.sections.map((s: any) => `${s.code}: ${s.count}${s.attempt ? ` (attempt ${s.attempt})` : ''} × ${s.marksPerQuestion} ${s.subjectCode}`).join(' · ')}</td>
                  <td>{v.totalMarks}</td><td>{v.durationMinutes} min</td><td>{v.setCount}{v.spec.allowRepeatAcrossSets ? '' : ', no repeats'}</td>
                  <td>{v.valid ? <Badge value="APPROVED" label="Valid" /> : <><Badge value="REJECTED" label="Invalid" /><ul className="small">{v.problems.map((p: string) => <li key={p}>{p}</li>)}</ul></>}</td>
                  <td>{!b.template && v.valid && <button className="btn btn-sm btn-secondary" onClick={async () => {
                    const r = await a.run(() => api.get<any[]>(`/api/vault/blueprint-versions/${v.id}/coverage`)); if (r) setCoverage({ ...coverage, [v.id]: r }); }}>Check question bank</button>}
                    {coverage[v.id] && <ul className="small">{coverage[v.id].map((c: any) => <li key={c.section}>{c.section}: {c.available}/{c.required} {c.sufficient ? '✓' : '✗ not enough'}</li>)}</ul>}</td></tr>))}</tbody></table>
          </div>);
      })}
    </>
  );
}

function BlueprintEditor({ exams, existing, spec, onDone }: { exams: any[]; existing?: any; spec?: any; onDone: () => void }) {
  const init = spec ? fromSpec(spec) : { f: { instructions: '', durationMinutes: 180, totalMarks: 0, sets: 2, allowRepeat: false }, secs: [blankSection(0)] };
  const [meta, setMeta] = useState({ name: '', examCode: exams[0]?.examCode ?? '', paperCode: '', template: false });
  const [f, setF] = useState<any>(init.f);
  const [secs, setSecs] = useState<Sec[]>(init.secs);
  const [result, setResult] = useState<any>(null);
  const a = useAction();
  const exam = exams.find((e) => e.examCode === meta.examCode);
  const computed = secs.reduce((t, s) => t + Number(s.marksPerQuestion) * (s.attempt === '' ? Number(s.count) : Number(s.attempt)), 0);
  const upd = (i: number, k: keyof Sec, v: any) => setSecs(secs.map((s, j) => (j === i ? { ...s, [k]: v } : s)));
  const save = async () => {
    const body = toSpec({ ...f, totalMarks: f.totalMarks || computed }, secs);
    const r = await a.run(() => existing ? api.post<any>(`/api/vault/blueprints/${existing.id}/versions`, body)
      : api.post<any>('/api/vault/blueprints', { ...meta, paperCode: meta.paperCode || exam?.configuration.papers[0]?.code, spec: body }));
    if (r) setResult(r.versions[r.versions.length - 1]);
  };
  return (
    <div className="card">
      <h2>{existing ? `New version of “${existing.name}”` : 'New blueprint'}</h2>
      {a.feedback}
      {!existing && <div className="grid grid-3">
        <Field label="Name"><input value={meta.name} onChange={(e) => setMeta({ ...meta, name: e.target.value })} /></Field>
        <label className="check" style={{ marginTop: '1.6rem' }}><input type="checkbox" checked={meta.template} onChange={(e) => setMeta({ ...meta, template: e.target.checked })} /><span>Reusable template (no exam)</span></label>
        {!meta.template && <><Field label="Exam"><select value={meta.examCode} onChange={(e) => setMeta({ ...meta, examCode: e.target.value, paperCode: '' })}>{exams.map((x) => <option key={x.examCode}>{x.examCode}</option>)}</select></Field>
          <Field label="Paper"><select value={meta.paperCode} onChange={(e) => setMeta({ ...meta, paperCode: e.target.value })}>{(exam?.configuration.papers ?? []).map((p: any) => <option key={p.code} value={p.code}>{p.code} – {p.name}</option>)}</select></Field></>}
      </div>}
      <div className="grid grid-3">
        <Field label="Duration (minutes)"><input type="number" value={f.durationMinutes} onChange={(e) => setF({ ...f, durationMinutes: e.target.value })} /></Field>
        <Field label="Total marks" hint={`Sections add up to ${computed}`}><input type="number" value={f.totalMarks || computed} onChange={(e) => setF({ ...f, totalMarks: e.target.value })} /></Field>
        <Field label="Paper sets"><input type="number" min={1} max={6} value={f.sets} onChange={(e) => setF({ ...f, sets: e.target.value })} /></Field>
      </div>
      <label className="check"><input type="checkbox" checked={f.allowRepeat} onChange={(e) => setF({ ...f, allowRepeat: e.target.checked })} /><span>Allow the same question in more than one set</span></label>
      <Field label="General instructions"><input value={f.instructions} onChange={(e) => setF({ ...f, instructions: e.target.value })} /></Field>
      {secs.map((s, i) => (
        <div className="bp-section" key={i}>
          <div className="grid grid-3">
            <Field label="Section code"><input value={s.code} onChange={(e) => upd(i, 'code', e.target.value.toUpperCase())} /></Field>
            <Field label="Title"><input value={s.title} onChange={(e) => upd(i, 'title', e.target.value)} /></Field>
            <Field label="Subject"><select value={s.subjectCode} onChange={(e) => upd(i, 'subjectCode', e.target.value)}>{['GA', 'CS', 'MATH', 'PHY', 'CHEM', 'BIO', 'ENG', 'REASON', 'QUANT', 'GK'].map((x) => <option key={x}>{x}</option>)}</select></Field>
            <Field label="Questions"><input type="number" min={1} value={s.count} onChange={(e) => upd(i, 'count', e.target.value)} /></Field>
            <Field label="Attempt (optional)" hint="e.g. any 2 of 3"><input type="number" min={1} value={s.attempt} onChange={(e) => upd(i, 'attempt', e.target.value)} /></Field>
            <Field label="Marks each / negative"><div className="row" style={{ flexWrap: 'nowrap' }}><input type="number" step="0.25" value={s.marksPerQuestion} onChange={(e) => upd(i, 'marksPerQuestion', e.target.value)} aria-label="Marks per question" />
              <input type="number" step="0.01" value={s.negativeMarks} onChange={(e) => upd(i, 'negativeMarks', e.target.value)} aria-label="Negative marks" /></div></Field>
            <Field label="Difficulty E / M / H" hint="Leave empty for no constraint"><div className="row" style={{ flexWrap: 'nowrap' }}>
              <input aria-label="Easy" value={s.easy} onChange={(e) => upd(i, 'easy', e.target.value)} /><input aria-label="Medium" value={s.medium} onChange={(e) => upd(i, 'medium', e.target.value)} /><input aria-label="Hard" value={s.hard} onChange={(e) => upd(i, 'hard', e.target.value)} /></div></Field>
            <Field label="Section instructions"><input value={s.instructions} onChange={(e) => upd(i, 'instructions', e.target.value)} /></Field>
          </div>
          <div className="field-label">Topic distribution <span className="muted small">(optional – exact number of questions per topic; topics must match the question bank)</span></div>
          {s.topics.map((t, k) => (
            <div className="row topic-row" key={k}>
              <input aria-label={`Topic ${k + 1} name`} placeholder="Topic, e.g. Algorithms" value={t.name}
                onChange={(e) => upd(i, 'topics', s.topics.map((x, j) => j === k ? { ...x, name: e.target.value } : x))} />
              <input aria-label={`Topic ${k + 1} questions`} type="number" min={1} value={t.count} style={{ width: 110 }}
                onChange={(e) => upd(i, 'topics', s.topics.map((x, j) => j === k ? { ...x, count: e.target.value } : x))} />
              <span className="small muted">questions</span>
              <button type="button" className="btn btn-sm btn-secondary" aria-label={`Remove topic ${k + 1}`} onClick={() => upd(i, 'topics', s.topics.filter((_, j) => j !== k))}>✕</button>
            </div>))}
          <button type="button" className="btn btn-sm btn-secondary" style={{ marginBottom: '.6rem' }} onClick={() => upd(i, 'topics', [...s.topics, { name: '', count: '1' }])}>+ Topic</button>
          <div className="field-label">Question types</div>
          <div className="chip-picker">{TYPES.map((t) => (
            <button type="button" key={t} className={`chip ${s.questionTypes.includes(t) ? 'on' : ''}`} aria-pressed={s.questionTypes.includes(t)}
              onClick={() => upd(i, 'questionTypes', s.questionTypes.includes(t) ? s.questionTypes.filter((x) => x !== t) : [...s.questionTypes, t])}>{TYPE_LABEL[t]}</button>))}</div>
          {secs.length > 1 && <button className="link small" onClick={() => setSecs(secs.filter((_, j) => j !== i))}>Remove section</button>}
        </div>))}
      <button className="btn btn-sm btn-secondary" onClick={() => setSecs([...secs, blankSection(secs.length)])}>+ Section</button>
      {result && (result.valid ? <Alert kind="success" title={`Version ${result.versionNo} saved and valid`} />
        : <Alert kind="warning" title={`Version ${result.versionNo} saved but not valid – papers cannot be generated from it`}><ul>{result.problems.map((p: string) => <li key={p}>{p}</li>)}</ul></Alert>)}
      <div className="row" style={{ marginTop: '1rem' }}><button className="btn" disabled={a.busy} onClick={save}>Validate and save</button><button className="link" onClick={onDone}>Close</button></div>
    </div>
  );
}
