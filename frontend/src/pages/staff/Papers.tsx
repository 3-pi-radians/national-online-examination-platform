import { useEffect, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api } from '../../api';
import { Alert, Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { TYPE_LABEL, useStaff } from '../../staff';
import { PaperDocument, Section, useAction } from './common';

/* eslint-disable @typescript-eslint/no-explicit-any */
const STATUSES = ['DRAFT', 'SUBMITTED', 'UNDER_REVIEW', 'APPROVED', 'REJECTED', 'FROZEN', 'ENCRYPTED', 'SCHEDULED', 'RELEASED'];
const FLOW = ['DRAFT', 'SUBMITTED', 'UNDER_REVIEW', 'APPROVED', 'FROZEN', 'ENCRYPTED', 'SCHEDULED', 'RELEASED'];

export function Papers() {
  const { can } = useStaff();
  const [status, setStatus] = useState('');
  const list = useLoad(() => api.get<any>(`/api/vault/papers?size=100${status ? `&status=${status}` : ''}`), [status]);
  const [creating, setCreating] = useState<'auto' | 'manual' | null>(null);
  return (
    <>
      <div className="card-head"><div><h1>Question papers</h1>
        <p className="muted">Draft → submitted → under review → approved → frozen → encrypted → scheduled → released. The creator never approves their own paper.</p></div>
        {can('PAPER_ASSEMBLE') && <div className="row"><button className="btn" onClick={() => setCreating('auto')}>Generate from blueprint</button>
          <button className="btn btn-secondary" onClick={() => setCreating('manual')}>Create manually</button></div>}</div>
      {creating && <CreatePaper mode={creating} onClose={() => setCreating(null)} />}
      <div className="toolbar"><select aria-label="Status" value={status} onChange={(e) => setStatus(e.target.value)} style={{ width: 'auto' }}>
        <option value="">All statuses</option>{STATUSES.map((s) => <option key={s}>{s}</option>)}</select></div>
      {list.loading ? <Spinner /> : list.error ? <ErrorAlert error={list.error} /> : list.data.items.length === 0 ? <Empty title="No papers" /> : (
        <div className="card table-wrap"><table><thead><tr><th>Paper</th><th>Exam / paper</th><th>Version</th><th>Status</th><th>Created</th></tr></thead>
          <tbody>{list.data.items.map((p: any) => (
            <tr key={p.id}><td><Link to={`/staff/papers/${p.id}`}><b>{p.title}</b></Link><div className="small muted mono">{p.paperRef}</div></td>
              <td>{p.examCode} / {p.paperCode}</td><td>v{p.latestVersionNo}</td><td><Badge value={p.latestStatus} /></td>
              <td className="small">{p.createdBy}<div className="muted">{fmtDate(p.createdAt)}</div></td></tr>))}</tbody></table></div>)}
    </>
  );
}

function CreatePaper({ mode, onClose }: { mode: 'auto' | 'manual'; onClose: () => void }) {
  const navigate = useNavigate();
  const bps = useLoad(() => api.get<any[]>('/api/vault/blueprints'));
  const exams = useLoad(() => api.get<any[]>('/api/vault/exams'));
  const a = useAction();
  const [auto, setAuto] = useState({ blueprintVersionId: '', title: '', seed: '' });
  const [man, setMan] = useState({ examCode: '', paperCode: '', title: '', durationMinutes: 180, sets: 1, instructions: '' });
  const [secs, setSecs] = useState([{ code: 'A', title: 'Section A', instructions: '', attempt: '' }]);
  if (bps.loading || exams.loading) return <Spinner />;
  const options = (bps.data ?? []).filter((b) => !b.template).flatMap((b) => b.versions.filter((v: any) => v.valid).map((v: any) => ({ id: v.id, label: `${b.name} – v${v.versionNo} (${b.examCode}/${b.paperCode})` })));
  const exam = (exams.data ?? []).find((e) => e.examCode === (man.examCode || exams.data?.[0]?.examCode));
  const create = async () => {
    const r = await a.run(() => mode === 'auto'
      ? api.post<any>('/api/vault/papers/auto', { blueprintVersionId: Number(auto.blueprintVersionId || options[0]?.id), title: auto.title || null, seed: auto.seed ? Number(auto.seed) : null })
      : api.post<any>('/api/vault/papers/manual', { ...man, examCode: exam?.examCode, paperCode: man.paperCode || exam?.configuration.papers[0]?.code,
        sections: secs.map((s) => ({ ...s, attempt: s.attempt ? Number(s.attempt) : null })) }));
    if (r) navigate(`/staff/papers/${r.summary.id}`);
  };
  return (
    <div className="card">
      <h2>{mode === 'auto' ? 'Generate paper sets from a blueprint' : 'Create a paper manually'}</h2>
      {a.feedback}
      {mode === 'auto' ? <div className="grid grid-3">
        <Field label="Blueprint version (valid only)"><select value={auto.blueprintVersionId} onChange={(e) => setAuto({ ...auto, blueprintVersionId: e.target.value })}>
          {options.map((o) => <option key={o.id} value={o.id}>{o.label}</option>)}</select></Field>
        <Field label="Title"><input value={auto.title} onChange={(e) => setAuto({ ...auto, title: e.target.value })} placeholder="Defaults to the blueprint name" /></Field>
        <Field label="Random seed (optional)" hint="Same seed + same bank = same selection"><input value={auto.seed} onChange={(e) => setAuto({ ...auto, seed: e.target.value.replace(/\D/g, '') })} /></Field>
      </div> : <>
        <div className="grid grid-3">
          <Field label="Exam"><select value={exam?.examCode ?? ''} onChange={(e) => setMan({ ...man, examCode: e.target.value, paperCode: '' })}>{(exams.data ?? []).map((x) => <option key={x.examCode}>{x.examCode}</option>)}</select></Field>
          <Field label="Paper"><select value={man.paperCode} onChange={(e) => setMan({ ...man, paperCode: e.target.value })}>{(exam?.configuration.papers ?? []).map((p: any) => <option key={p.code} value={p.code}>{p.code} – {p.name}</option>)}</select></Field>
          <Field label="Title"><input value={man.title} onChange={(e) => setMan({ ...man, title: e.target.value })} /></Field>
          <Field label="Duration (minutes)"><input type="number" value={man.durationMinutes} onChange={(e) => setMan({ ...man, durationMinutes: Number(e.target.value) })} /></Field>
          <Field label="Number of sets"><input type="number" min={1} max={6} value={man.sets} onChange={(e) => setMan({ ...man, sets: Number(e.target.value) })} /></Field>
          <Field label="Instructions"><input value={man.instructions} onChange={(e) => setMan({ ...man, instructions: e.target.value })} /></Field>
        </div>
        <h3>Sections</h3>
        {secs.map((s, i) => <div className="row" key={i} style={{ marginBottom: '.4rem', flexWrap: 'nowrap' }}>
          <input aria-label="Section code" style={{ width: 70 }} value={s.code} onChange={(e) => setSecs(secs.map((x, j) => j === i ? { ...x, code: e.target.value.toUpperCase() } : x))} />
          <input aria-label="Section title" value={s.title} onChange={(e) => setSecs(secs.map((x, j) => j === i ? { ...x, title: e.target.value } : x))} />
          <input aria-label="Attempt" placeholder="Attempt (optional)" style={{ width: 160 }} value={s.attempt} onChange={(e) => setSecs(secs.map((x, j) => j === i ? { ...x, attempt: e.target.value } : x))} />
        </div>)}
        <button className="btn btn-sm btn-secondary" onClick={() => setSecs([...secs, { code: String.fromCharCode(65 + secs.length), title: '', instructions: '', attempt: '' }])}>+ Section</button>
      </>}
      <div className="row" style={{ marginTop: '1rem' }}><button className="btn" disabled={a.busy} onClick={create}>{a.busy ? 'Working…' : 'Create'}</button><button className="link" onClick={onClose}>Cancel</button></div>
    </div>
  );
}

export function PaperDetail() {
  const { id } = useParams();
  const { can } = useStaff();
  const [d, setD] = useState<any>(null);
  const [comment, setComment] = useState('');
  const [doc, setDoc] = useState<any>(null);
  const [picker, setPicker] = useState(false);
  const [scheduling, setScheduling] = useState(false);
  const a = useAction();
  const load = () => api.get<any>(`/api/vault/papers/${id}`).then(setD).catch(a.setError);
  useEffect(() => { load(); }, [id]);
  if (!d) return a.error ? <ErrorAlert error={a.error} /> : <Spinner />;
  const v = d.versions[d.versions.length - 1];
  const act = async (fn: () => Promise<any>, msg: string) => { const r = await a.run(fn, msg); if (r && r.summary) setD(r); else if (r) load(); };
  const step = FLOW.indexOf(v.status);
  return (
    <>
      <Link to="/staff/papers" className="small">← Papers</Link>
      <div className="card-head"><div><h1>{d.summary.title}</h1><div className="muted"><span className="mono">{d.summary.paperRef}</span> · {d.summary.examCode} / {d.summary.paperCode} · version {v.versionNo} · {v.mode === 'AUTO' ? 'generated from blueprint' : 'manual'}</div></div>
        <Badge value={v.status} /></div>
      <ol className="flow">{FLOW.map((s, i) => <li key={s} className={i < step ? 'done' : i === step ? 'current' : ''}>{s.replace('_', ' ').toLowerCase()}</li>)}</ol>
      {a.feedback}
      <div className="card">
        <div className="row">
          {d.actions.submit && <button className="btn" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/submit`), 'Submitted for review')}>Submit for review</button>}
          {d.actions.claimReview && <button className="btn" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/review/claim`), 'Review started')}>Start review</button>}
          {d.actions.reopen && <button className="btn btn-secondary" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/reopen`), 'Re-opened for revision')}>Revise</button>}
          {d.actions.freeze && <button className="btn" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/freeze`), 'Frozen: content is now immutable')}>Freeze approved version</button>}
          {d.actions.seal && <button className="btn" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/seal`), 'Encrypted into the vault')}>Encrypt into vault</button>}
          {d.actions.schedule && <button className="btn" onClick={() => setScheduling(true)}>Schedule release…</button>}
          {d.actions.newVersion && <button className="btn btn-secondary" disabled={a.busy} onClick={() => { if (confirm('Create a new version? The current one will be superseded and must be reviewed again.')) act(() => api.post(`/api/vault/papers/${d.summary.id}/versions`), 'New draft version created'); }}>Create new version</button>}
          {['SCHEDULED', 'RELEASED'].includes(v.status) && <Link className="btn btn-secondary" to="/staff/ceremonies">Key ceremonies →</Link>}
        </div>
        {d.actions.decide && <div style={{ marginTop: '1rem' }}>
          <Field label="Review comment" hint="Required to reject"><input value={comment} onChange={(e) => setComment(e.target.value)} /></Field>
          <div className="row"><button className="btn btn-success" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/review`, { decision: 'APPROVE', comment }), 'Approved')}>Approve paper</button>
            <button className="btn btn-danger" disabled={a.busy} onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/review`, { decision: 'REJECT', comment }), 'Rejected')}>Reject</button>
            <button className="btn btn-secondary" disabled={a.busy || !comment} onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/review`, { decision: 'COMMENT', comment }), 'Comment added')}>Comment</button></div></div>}
        {v.structureProblems?.length > 0 && <Alert kind="warning" title="Not ready for review"><ul>{v.structureProblems.map((p: string) => <li key={p}>{p}</li>)}</ul></Alert>}
        <dl className="kv small" style={{ marginTop: '1rem' }}>
          <dt>Duration / marks</dt><dd>{v.durationMinutes} min · {v.totalMarks} marks</dd>
          <dt>Created</dt><dd>{v.createdBy} · {fmtDate(v.createdAt)}</dd>
          {v.reviewer && <><dt>Reviewer</dt><dd>{v.reviewer}</dd></>}
          {v.approvedBy && <><dt>Approved</dt><dd>{v.approvedBy} · {fmtDate(v.approvedAt)}</dd></>}
          {v.frozenAt && <><dt>Frozen</dt><dd>{fmtDate(v.frozenAt)} · content hash <span className="mono">{v.contentHash?.slice(0, 20)}…</span></dd></>}
          {v.encryptedAt && <><dt>Encrypted</dt><dd>{fmtDate(v.encryptedAt)}</dd></>}
          {v.releasedAt && <><dt>Released</dt><dd>{fmtDate(v.releasedAt)}</dd></>}
        </dl>
      </div>
      {scheduling && <ScheduleRelease versionId={v.id} examCode={d.summary.examCode} examBody={d.summary.examBodyCode} onDone={() => { setScheduling(false); load(); }} />}

      <div className="grid grid-2">
        <div>
          {v.sets.map((s: any) => (
            <Section key={s.label} title={`Set ${s.label} · ${s.questionCount} questions`} actions={<>
              {v.contentVisible && <><button className="btn btn-sm btn-secondary" onClick={() => a.run(() => api.get(`/api/vault/paper-versions/${v.id}/preview?set=${s.label}`)).then((r) => r && setDoc(r))}>Preview paper</button>
                <button className="btn btn-sm btn-secondary" onClick={() => a.run(() => api.get(`/api/vault/paper-versions/${v.id}/preview?set=${s.label}&answers=true`)).then((r) => r && setDoc(r))}>Answer key</button></>}
              {!v.contentVisible && can('VAULT_MANAGE') && ['ENCRYPTED', 'SCHEDULED', 'RELEASED'].includes(v.status) && <button className="btn btn-sm btn-secondary"
                onClick={() => a.run(() => api.get(`/api/vault/paper-versions/${v.id}/sealed-paper?set=${s.label}`)).then((r) => r && setDoc(r))}>Decrypt from vault</button>}
              {v.status === 'RELEASED' && can('ANSWER_KEY_EXPORT') && <button className="btn btn-sm btn-secondary"
                onClick={() => a.run(() => api.get(`/api/vault/paper-versions/${v.id}/answer-key?set=${s.label}`)).then((r) => r && setDoc(r))}>Answer key (vault)</button>}</>}>
              {!v.contentVisible && <p className="small muted">Sealed: question content is shown only through the vault (decryption is audited).</p>}
              {s.sections.map((sec: any) => (
                <div key={sec.code} className="paper-section">
                  <div className="paper-doc-section-title">Section {sec.code} – {sec.title}{sec.attempt ? ` (attempt ${sec.attempt})` : ''}</div>
                  {v.contentVisible && <ol className="paper-items">{sec.items.map((it: any, idx: number) => (
                    <li key={it.id}><span className="mono small">{it.questionCode}</span> <span className="small muted">{TYPE_LABEL[it.questionType]} · {it.difficulty} · {it.topic} · {it.marks}{Number(it.negativeMarks) > 0 ? `/−${it.negativeMarks}` : ''}</span>
                      <div className="small">{it.stemPreview}</div>
                      {d.actions.edit && <div className="row">
                        <button className="btn btn-sm btn-secondary" disabled={idx === 0} aria-label="Move up" onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/items/${it.id}/move?direction=-1`), '')}>↑</button>
                        <button className="btn btn-sm btn-secondary" disabled={idx === sec.items.length - 1} aria-label="Move down" onClick={() => act(() => api.post(`/api/vault/paper-versions/${v.id}/items/${it.id}/move?direction=1`), '')}>↓</button>
                        <button className="btn btn-sm btn-secondary" onClick={() => act(() => api.del(`/api/vault/paper-versions/${v.id}/items/${it.id}`), 'Removed')}>Remove</button></div>}
                    </li>))}</ol>}
                </div>))}
            </Section>))}
          {d.actions.edit && <button className="btn" onClick={() => setPicker(!picker)}>{picker ? 'Close question picker' : '+ Add questions'}</button>}
          {picker && <QuestionPicker version={v} onAdd={(setLabel, sectionCode, qv) => act(() => api.post(`/api/vault/paper-versions/${v.id}/items`,
            { setLabel, sectionCode, questionVersionId: qv }), 'Question added')} />}
        </div>
        <div>
          {doc && <div className="card"><div className="card-head"><h3 style={{ margin: 0 }}>{doc.document === 'ANSWER_KEY' ? 'Answer key' : 'Question paper'}</h3>
            <button className="link" onClick={() => setDoc(null)}>Close</button></div><PaperDocument doc={doc} /></div>}
          {['ENCRYPTED', 'SCHEDULED', 'RELEASED'].includes(v.status) && can('VAULT_MANAGE') && <VaultObjects versionId={v.id} />}
          {v.status === 'RELEASED' && can('ANSWER_KEY_EXPORT') && <AnswerKeyExports versionId={v.id} sets={v.sets.map((s: any) => s.label)} />}
          <div className="card"><h3>Review and approval history</h3>
            <ul className="timeline">{v.history.map((h: any, i: number) => <li key={i}><b>{h.action}</b> <span className="small muted">{h.actor} · {fmtDate(h.at)}</span>{h.comment && <div className="small">{h.comment}</div>}</li>)}</ul></div>
          {d.versions.length > 1 && <div className="card"><h3>Earlier versions</h3>
            <table><tbody>{d.versions.slice(0, -1).reverse().map((x: any) => <tr key={x.id}><td>v{x.versionNo}</td><td><Badge value={x.status} /></td><td className="small">{fmtDate(x.createdAt)}</td></tr>)}</tbody></table></div>}
        </div>
      </div>
    </>
  );
}

function QuestionPicker({ version, onAdd }: { version: any; onAdd: (set: string, section: string, questionVersionId: number) => void }) {
  const [subject, setSubject] = useState('');
  const [q, setQ] = useState('');
  const [target, setTarget] = useState({ set: version.sets[0]?.label, section: version.sets[0]?.sections[0]?.code });
  const list = useLoad(() => api.get<any>(`/api/vault/questions?scope=approved&size=50${subject ? `&subject=${subject}` : ''}${q ? `&q=${encodeURIComponent(q)}` : ''}`), [subject, q]);
  const add = async (questionId: number) => {
    const detail = await api.get<any>(`/api/vault/questions/${questionId}`);
    const approved = detail.versions.find((x: any) => x.status === 'APPROVED');
    if (approved) onAdd(target.set, target.section, approved.id);
  };
  return (
    <div className="card">
      <h3>Approved questions</h3>
      <div className="row">
        <select aria-label="Target set" value={target.set} onChange={(e) => setTarget({ ...target, set: e.target.value })} style={{ width: 'auto' }}>{version.sets.map((s: any) => <option key={s.label} value={s.label}>Set {s.label}</option>)}</select>
        <select aria-label="Target section" value={target.section} onChange={(e) => setTarget({ ...target, section: e.target.value })} style={{ width: 'auto' }}>{version.sets[0].sections.map((s: any) => <option key={s.code} value={s.code}>Section {s.code}</option>)}</select>
        <select aria-label="Filter subject" value={subject} onChange={(e) => setSubject(e.target.value)} style={{ width: 'auto' }}><option value="">All subjects</option>{['GA', 'CS', 'MATH', 'PHY'].map((x) => <option key={x}>{x}</option>)}</select>
        <input type="search" aria-label="Search approved questions" placeholder="Search" value={q} onChange={(e) => setQ(e.target.value)} style={{ width: 200 }} />
      </div>
      {list.loading ? <Spinner /> : <table><tbody>{list.data.items.map((x: any) => (
        <tr key={x.id}><td className="mono small">{x.questionCode}</td><td className="small">{x.subjectCode} · {x.topic}<div className="muted">{TYPE_LABEL[x.questionType]} · {x.difficulty} · {x.marks} marks · used {x.usageCount}×</div><div>{x.stemPreview}</div></td>
          <td><button className="btn btn-sm" onClick={() => add(x.id)}>Add</button></td></tr>))}</tbody></table>}
    </div>
  );
}

function ScheduleRelease({ versionId, examCode, examBody, onDone }: { versionId: number; examCode: string; examBody: string; onDone: () => void }) {
  const custodians = useLoad(() => api.get<any[]>(`/api/vault/custodians?examBody=${examBody}`));
  const exam = useLoad(() => api.get<any>(`/api/vault/exams/${examCode}`));
  const [picked, setPicked] = useState<number[]>([]);
  const [k, setK] = useState(2);
  const [when, setWhen] = useState('');
  const a = useAction();
  if (custodians.loading || exam.loading) return <Spinner />;
  const shifts = exam.data?.configuration.shifts ?? [];
  const first = shifts.map((s: any) => s.startsAt).sort()[0];
  return (
    <div className="card">
      <h2>Schedule release (key ceremony)</h2>
      <p className="small muted">Each centre and shift gets an encrypted bundle under a fresh release key. The key is split into one Shamir share per custodian;
        any {k} of {picked.length || 'n'} shares can rebuild it. Release also needs the scheduled time and SA3's receipt of every bundle.</p>
      {a.feedback}
      <div className="field-label">Key custodians for {examBody} <span className="muted small">– click to select at least 2 ({picked.length} of {custodians.data!.length} selected)</span></div>
      <div className="chip-picker">{custodians.data!.map((c) => <button type="button" key={c.id} className={`chip chip-check ${picked.includes(c.id) ? 'on' : ''}`} aria-pressed={picked.includes(c.id)}
        onClick={() => setPicked(picked.includes(c.id) ? picked.filter((x) => x !== c.id) : [...picked, c.id])}>
        <span className="chip-box" aria-hidden>{picked.includes(c.id) ? '✓' : ''}</span>{c.name} <span className="mono small">{c.staffCode}</span></button>)}</div>
      {custodians.data!.length < 2 && <Alert kind="warning">At least two approved key custodians for {examBody} are needed. Ask the system administrator to approve more.</Alert>}
      <div className="grid grid-3">
        <Field label="Approvals required (k)" hint={picked.length >= 2 ? `${k} of ${picked.length} custodians must approve` : undefined}
          error={picked.length >= 2 && (k < 2 || k > picked.length) ? `Choose between 2 and ${picked.length}` : undefined}>
          <input type="number" min={2} max={Math.max(2, picked.length)} value={k} onChange={(e) => setK(Number(e.target.value))} /></Field>
        <Field label="Release not before" hint={first ? `First shift starts ${fmtDate(first)}` : 'No shifts configured in SA1'}><input type="datetime-local" value={when} onChange={(e) => setWhen(e.target.value)} /></Field>
        <Field label="Centres × shifts"><div className="small">{exam.data.configuration.cities.length} centres × {shifts.length} shifts</div></Field>
      </div>
      {(() => {
        const why = picked.length < 2 ? 'Select at least two key custodians above.' : k < 2 || k > picked.length ? `Approvals required must be between 2 and ${picked.length}.`
          : !when ? 'Choose the release time.' : first && new Date(when) > new Date(first) ? 'The release time must be before the first shift.' : null;
        return why && <p className="small" style={{ color: 'var(--amber)' }}>{why}</p>;
      })()}
      <div className="row"><button className="btn" disabled={a.busy || picked.length < 2 || k < 2 || k > picked.length || !when} onClick={async () => {
        const r = await a.run(() => api.post('/api/vault/key-ceremonies', { paperVersionId: versionId, custodianIds: picked, threshold: k, releaseNotBefore: new Date(when).toISOString() }));
        if (r) onDone(); }}>Create bundles and split key</button><button className="link" onClick={onDone}>Cancel</button></div>
    </div>
  );
}

function VaultObjects({ versionId }: { versionId: number }) {
  const objs = useLoad(() => api.get<any[]>(`/api/vault/paper-versions/${versionId}/objects`), [versionId]);
  const a = useAction();
  const [report, setReport] = useState<any>(null);
  return (
    <div className="card">
      <div className="card-head"><h3 style={{ margin: 0 }}>Vault objects</h3>
        <button className="btn btn-sm btn-secondary" disabled={a.busy} onClick={() => a.run(() => api.post(`/api/vault/paper-versions/${versionId}/verify`)).then(setReport)}>Verify integrity</button></div>
      {a.feedback}
      {report && (report.failures.length === 0 ? <Alert kind="success">{report.verified} of {report.objects} objects decrypted and matched their hashes.</Alert>
        : <Alert kind="error" title="Integrity failures"><ul>{report.failures.map((f: string) => <li key={f}>{f}</li>)}</ul></Alert>)}
      {objs.loading ? <Spinner /> : <table><thead><tr><th>Object</th><th>Compartment</th><th>Set</th><th>Key</th><th>Size</th></tr></thead>
        <tbody>{(objs.data ?? []).map((o) => <tr key={o.objectRef}><td className="mono small">{o.objectRef}<div className="muted">{o.objectType} r{o.revisionNo}</div></td>
          <td className="small">{o.compartment}</td><td>{o.setLabel}</td><td className="small mono">{o.keyRef}<div className="muted">{o.kmsAlias} v{o.kmsKeyVersion}</div></td>
          <td className="small">{o.ciphertextBytes} B<div className="muted mono">{o.ciphertextSha256.slice(0, 12)}…</div></td></tr>)}</tbody></table>}
      <p className="small muted">AES-256-GCM with a separate data key per document; data keys are wrapped by the KMS (simulated HSM). Plaintext is never stored.</p>
    </div>
  );
}

function AnswerKeyExports({ versionId, sets }: { versionId: number; sets: string[] }) {
  const list = useLoad(() => api.get<any[]>(`/api/vault/paper-versions/${versionId}/answer-key-exports`), [versionId]);
  const a = useAction();
  const [rev, setRev] = useState({ set: sets[0], section: 'A', q: '1', key: '{"correct":"B"}', reason: '' });
  return (
    <div className="card">
      <div className="card-head"><h3 style={{ margin: 0 }}>Answer keys → SA4 (evaluation)</h3>
        <button className="btn btn-sm" disabled={a.busy} onClick={async () => { const r = await a.run(() => api.post(`/api/vault/paper-versions/${versionId}/answer-key-exports`), 'Exported to SA4'); if (r) list.reload(); }}>Export to SA4</button></div>
      {a.feedback}
      <p className="small muted">Allowed only after release and the end of the last shift. The package is encrypted for SA4's transport key (simulated receiver).</p>
      {(list.data ?? []).length > 0 && <table><tbody>{list.data!.map((e) => <tr key={e.exportRef}><td className="mono small">{e.exportRef}</td><td>revision {e.revisionNo}</td><td><Badge value={e.status} /></td><td className="small">{fmtDate(e.exportedAt)}</td></tr>)}</tbody></table>}
      <details><summary className="small">Revise an answer (after an upheld challenge)</summary>
        <div className="grid grid-3">
          <Field label="Set"><select value={rev.set} onChange={(e) => setRev({ ...rev, set: e.target.value })}>{sets.map((s) => <option key={s}>{s}</option>)}</select></Field>
          <Field label="Section"><input value={rev.section} onChange={(e) => setRev({ ...rev, section: e.target.value.toUpperCase() })} /></Field>
          <Field label="Question no."><input value={rev.q} onChange={(e) => setRev({ ...rev, q: e.target.value })} /></Field>
        </div>
        <Field label="Revised key (JSON)"><input className="mono" value={rev.key} onChange={(e) => setRev({ ...rev, key: e.target.value })} /></Field>
        <Field label="Reason / challenge reference"><input value={rev.reason} onChange={(e) => setRev({ ...rev, reason: e.target.value })} /></Field>
        <button className="btn btn-sm" disabled={a.busy} onClick={() => a.run(() => api.post(`/api/vault/paper-versions/${versionId}/answer-key/${rev.set}/revisions`,
          { changes: [{ q: Number(rev.q), sectionCode: rev.section, key: JSON.parse(rev.key), reason: rev.reason }] }), 'New answer-key revision sealed')}>Seal revised key</button>
      </details>
    </div>
  );
}
