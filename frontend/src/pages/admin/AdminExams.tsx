import { useEffect, useState, type FormEvent } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { api } from '../../api';
import { useAuth } from '../../auth';
import { Alert, Badge, ErrorAlert, Field, Spinner, fmtDate, rupees, useLoad } from '../../components/ui';
import type { City, Exam, FeeRuleDto, Paper } from '../../types';

const LANGUAGES = ['English', 'Hindi', 'Assamese', 'Bengali', 'Gujarati', 'Kannada', 'Malayalam', 'Marathi', 'Odia', 'Punjabi', 'Tamil', 'Telugu', 'Urdu'];

const CONCESSION_PRESETS: FeeRuleDto[] = [
  { ruleCode: 'SC_EXEMPT', description: 'SC candidates are exempt', conditionType: 'CATEGORY', conditionValue: 'SC', adjustmentType: 'WAIVE', adjustmentValue: 0 },
  { ruleCode: 'ST_EXEMPT', description: 'ST candidates are exempt', conditionType: 'CATEGORY', conditionValue: 'ST', adjustmentType: 'WAIVE', adjustmentValue: 0 },
  { ruleCode: 'PWD_EXEMPT', description: 'PwD candidates are exempt', conditionType: 'PWD', conditionValue: 'true', adjustmentType: 'WAIVE', adjustmentValue: 0 },
  { ruleCode: 'WOMEN_HALF', description: 'Women: 50% concession', conditionType: 'GENDER', conditionValue: 'F', adjustmentType: 'PERCENT_OFF', adjustmentValue: 50 },
  { ruleCode: 'OBC_HALF', description: 'OBC-NCL: 50% concession', conditionType: 'CATEGORY', conditionValue: 'OBC', adjustmentType: 'PERCENT_OFF', adjustmentValue: 50 },
];

const DOC_TYPES: [string, string][] = [
  ['CLASS_10_MARKSHEET', 'Class 10 marksheet'], ['CLASS_12_MARKSHEET', 'Class 12 marksheet'], ['GRADUATION_MARKSHEET', 'Graduation marksheet'],
  ['POST_GRADUATION_MARKSHEET', 'Post-graduation marksheet'], ['CATEGORY_CERTIFICATE', 'Category certificate'], ['PWD_CERTIFICATE', 'PwD certificate'],
];

export function AdminExams() {
  const { can } = useAuth();
  const { data, error, loading, reload } = useLoad(() => api.get<Exam[]>('/api/admin/exams'));
  const [err, setErr] = useState<unknown>(null);
  if (!can('EXAM_MANAGE')) return <Alert kind="error">You do not have permission to manage examinations.</Alert>;
  if (loading) return <Spinner />;
  const toggle = async (e: Exam) => {
    setErr(null);
    try { await api.post(`/api/admin/exams/${e.id}/${e.published ? 'unpublish' : 'publish'}`); reload(); } catch (x) { setErr(x); }
  };
  return (
    <>
      <div className="card-head"><h1>Examinations</h1><Link className="btn" to="/admin/exams/new">+ New examination</Link></div>
      <ErrorAlert error={error || err} />
      <div className="card table-wrap"><table>
        <thead><tr><th>Examination</th><th>Body</th><th>Window</th><th>Fee</th><th>Rules</th><th>Status</th><th /></tr></thead>
        <tbody>{(data ?? []).map((e) => (
          <tr key={e.id}>
            <td><b>{e.name}</b><div className="mono small muted">{e.code} · series {e.seriesCode}</div></td>
            <td className="small">{e.examBodyName}</td>
            <td className="small">{fmtDate(e.applicationOpenAt, false)} – {fmtDate(e.applicationCloseAt, false)}<div>{e.applicationOpen ? <Badge value="OPEN" /> : <Badge value="CLOSED" />}</div></td>
            <td>{rupees(e.baseFeePaise)}</td>
            <td>{e.activeRuleVersion ? `v${e.activeRuleVersion}` : <Badge value="MISSING" label="none" />}</td>
            <td>{e.published ? <Badge value="APPROVED" label="Published" /> : <Badge value="DRAFT" label="Unpublished" />}</td>
            <td className="row"><Link className="btn btn-sm btn-secondary" to={`/admin/exams/${e.id}`}>Edit</Link>
              <button className="btn btn-sm btn-secondary" onClick={() => toggle(e)}>{e.published ? 'Unpublish' : 'Publish'}</button></td>
          </tr>))}</tbody>
      </table></div>
    </>
  );
}

interface RuleVersion { id: number; versionNo: number; active: boolean; createdBy: string; createdAt: string; rulesJson: string }

const toLocal = (iso: string) => new Date(new Date(iso).getTime() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16);
const fromLocal = (local: string) => new Date(local).toISOString();

function PapersEditor({ exam, onSaved, onError }: { exam: Exam; onSaved: (e: Exam, msg: string) => void; onError: (e: unknown) => void }) {
  const [max, setMax] = useState(exam.maxPapers);
  const [perPaper, setPerPaper] = useState(exam.feePerPaper);
  const [rows, setRows] = useState<Paper[]>(exam.papers);
  const [busy, setBusy] = useState(false);
  const known = new Set(exam.papers.map((p) => p.code));
  const upd = (i: number, k: keyof Paper, v: string | boolean) => setRows(rows.map((x, j) => (j === i ? { ...x, [k]: v } : x)));
  const save = async () => {
    setBusy(true);
    try {
      const saved = await api.put<Exam>(`/api/admin/exams/${exam.id}/papers`, {
        maxPapers: max, feePerPaper: perPaper,
        papers: rows.filter((r) => r.code.trim() && r.name.trim()).map((r) => ({ ...r, code: r.code.trim().toUpperCase() })),
      });
      setRows(saved.papers); setMax(saved.maxPapers); setPerPaper(saved.feePerPaper);
      onSaved(saved, 'Papers saved.');
    } catch (e) { onError(e); } finally { setBusy(false); }
  };
  return (
    <div className="card">
      <h2>Papers / subjects</h2>
      <p className="muted small">For examinations such as GATE (CS, ME, CE …) or JEE Main (Paper 1, 2A, 2B). Candidates choose their paper(s) together with their city preferences. Set the maximum to 0 for an examination without a paper choice.</p>
      <div className="row" style={{ marginBottom: '.75rem' }}>
        <Field label="Papers a candidate may choose"><input type="number" min={0} max={5} value={max} onChange={(e) => setMax(Number(e.target.value))} style={{ width: 120 }} /></Field>
        <label className="check" style={{ marginTop: '1.2rem' }}><input type="checkbox" checked={perPaper} onChange={(e) => setPerPaper(e.target.checked)} /><span>Charge the fee per paper</span></label>
      </div>
      <table><thead><tr><th>Code</th><th>Paper name</th><th>Stream / group</th><th>Active</th></tr></thead><tbody>{rows.map((r, i) => (
        <tr key={i}>
          <td><input aria-label={`Paper ${i + 1} code`} value={r.code} disabled={known.has(r.code) && !!r.code} onChange={(e) => upd(i, 'code', e.target.value.toUpperCase().replace(/[^A-Z0-9-]/g, ''))} style={{ maxWidth: 110 }} /></td>
          <td><input aria-label={`Paper ${i + 1} name`} value={r.name} onChange={(e) => upd(i, 'name', e.target.value)} /></td>
          <td><input aria-label={`Paper ${i + 1} stream`} value={r.stream ?? ''} onChange={(e) => upd(i, 'stream', e.target.value)} placeholder="e.g. Engineering" /></td>
          <td><input aria-label={`Paper ${i + 1} active`} type="checkbox" style={{ width: 'auto' }} checked={r.active} onChange={(e) => upd(i, 'active', e.target.checked)} /></td>
        </tr>))}</tbody></table>
      <div className="row" style={{ marginTop: '.5rem' }}>
        <button type="button" className="btn btn-sm btn-secondary" onClick={() => setRows([...rows, { code: '', name: '', stream: '', active: true }])}>+ Add paper</button>
        <span className="spacer" />
        <button type="button" className="btn" disabled={busy} onClick={save}>{busy ? 'Saving…' : 'Save papers'}</button>
      </div>
      <p className="small muted">Papers are never deleted (applications may reference them); untick “Active” instead.</p>
    </div>
  );
}

export function AdminExamEdit() {
  const { id } = useParams();
  const navigate = useNavigate();
  const isNew = !id;
  const [exam, setExam] = useState<Exam | null>(null);
  const [form, setForm] = useState({
    code: '', examBodyCode: 'NTA', seriesCode: '', name: '', description: '', eligibilitySummary: '', requiredQualification: 'CLASS_12',
    instructions: '', open: toLocal(new Date().toISOString()), close: toLocal(new Date(Date.now() + 30 * 864e5).toISOString()),
    fee: '1000', allowMultiple: false, languages: 'English, Hindi',
  });
  const [cities, setCities] = useState<City[]>([]);
  const [docs, setDocs] = useState<Record<string, { on: boolean; mandatory: boolean }>>({});
  const [fees, setFees] = useState<FeeRuleDto[]>([]);
  const [versions, setVersions] = useState<RuleVersion[]>([]);
  const [rulesJson, setRulesJson] = useState('{\n  "asOnDate": "2027-01-01",\n  "rules": [\n    {"type": "QUALIFICATION", "minLevel": "CLASS_12"}\n  ]\n}');
  const [activate, setActivate] = useState(true);
  const [error, setError] = useState<unknown>(null);
  const [msg, setMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const loadVersions = async (examId: number) => {
    const v = await api.get<RuleVersion[]>(`/api/admin/exams/${examId}/rule-versions`);
    setVersions(v);
    const active = v.find((x) => x.active) ?? v[0];
    if (active) setRulesJson(JSON.stringify(JSON.parse(active.rulesJson), null, 2));
  };

  useEffect(() => {
    if (isNew) return;
    api.get<Exam>(`/api/admin/exams/${id}`).then((e) => {
      setExam(e);
      setForm({ code: e.code, examBodyCode: e.examBodyCode, seriesCode: e.seriesCode, name: e.name, description: e.description ?? '',
        eligibilitySummary: e.eligibilitySummary ?? '', requiredQualification: e.requiredQualification, instructions: e.instructions ?? '',
        open: toLocal(e.applicationOpenAt), close: toLocal(e.applicationCloseAt), fee: String(e.baseFeePaise / 100),
        allowMultiple: e.allowMultipleApplications, languages: e.languages.join(', ') });
      setCities(e.cities);
      setDocs(Object.fromEntries(e.requiredDocuments.map((d) => [d.docType, { on: true, mandatory: d.mandatory }])));
      setFees(e.feeRules);
      loadVersions(e.id);
    }).catch(setError);
  }, [id, isNew]);

  const set = (k: keyof typeof form, v: string | boolean) => setForm({ ...form, [k]: v });
  const langList = form.languages.split(',').map((x) => x.trim()).filter(Boolean);
  const setLangs = (xs: string[]) => set('languages', xs.join(', '));

  const save = async (ev: FormEvent) => {
    ev.preventDefault();
    setBusy(true); setError(null); setMsg(null);
    const body = {
      code: form.code.trim().toUpperCase(), examBodyCode: form.examBodyCode, seriesCode: form.seriesCode.trim().toUpperCase(), name: form.name,
      description: form.description, eligibilitySummary: form.eligibilitySummary, requiredQualification: form.requiredQualification,
      instructions: form.instructions, applicationOpenAt: fromLocal(form.open), applicationCloseAt: fromLocal(form.close),
      baseFeePaise: Math.round(parseFloat(form.fee || '0') * 100), allowMultipleApplications: form.allowMultiple,
      languages: form.languages.split(',').map((s) => s.trim()).filter(Boolean),
      cities: cities.filter((c) => c.cityName.trim()).map((c) => ({ cityName: c.cityName, stateName: c.stateName, active: c.active ?? true })),
      requiredDocuments: Object.entries(docs).filter(([, v]) => v.on).map(([docType, v]) => ({ docType, mandatory: v.mandatory })),
      feeRules: fees,
    };
    try {
      const saved = isNew ? await api.post<Exam>('/api/admin/exams', body) : await api.put<Exam>(`/api/admin/exams/${id}`, body);
      setMsg('Examination saved.');
      if (isNew) navigate(`/admin/exams/${saved.id}`, { replace: true }); else setExam(saved);
    } catch (e) { setError(e); } finally { setBusy(false); }
  };

  const addVersion = async () => {
    setBusy(true); setError(null); setMsg(null);
    try {
      await api.post(`/api/admin/exams/${exam!.id}/rule-versions`, { rulesJson, activate });
      setMsg('New rule version stored.');
      await loadVersions(exam!.id);
    } catch (e) { setError(e); } finally { setBusy(false); }
  };

  const activateVersion = async (v: RuleVersion) => {
    try { await api.post(`/api/admin/exams/${exam!.id}/rule-versions/${v.id}/activate`); await loadVersions(exam!.id); setMsg(`Version ${v.versionNo} activated.`); } catch (e) { setError(e); }
  };

  if (!isNew && !exam && !error) return <Spinner />;
  return (
    <>
      <Link to="/admin/exams" className="small">← Examinations</Link>
      <h1>{isNew ? 'New examination' : exam?.name}</h1>
      {msg && <Alert kind="success" onClose={() => setMsg(null)}>{msg}</Alert>}
      <ErrorAlert error={error} />
      <form onSubmit={save} className="exam-form">
        <section className="card form-section">
          <div className="form-section-head"><span className="form-step">1</span><div><h2>Examination details</h2><p className="muted small">Identity of the examination and what candidates read about it.</p></div></div>
          <div className="grid grid-3">
            <Field label="Code" hint={isNew ? 'e.g. NEET-UG-27 – cannot be changed later' : 'Fixed after creation'}><input value={form.code} onChange={(e) => set('code', e.target.value.toUpperCase())} disabled={!isNew} required placeholder="EXAM-CODE-27" /></Field>
            <Field label="Examination body"><select value={form.examBodyCode} onChange={(e) => set('examBodyCode', e.target.value)}>
              {['NTA', 'SSC', 'IBPS', 'STATE', 'GATE'].map((b) => <option key={b}>{b}</option>)}</select></Field>
            <Field label="Series code" hint="Groups yearly cycles for attempt limits"><input value={form.seriesCode} onChange={(e) => set('seriesCode', e.target.value.toUpperCase())} required placeholder="e.g. NEET-UG" /></Field>
          </div>
          <Field label="Name"><input value={form.name} onChange={(e) => set('name', e.target.value)} required placeholder="National Eligibility cum Entrance Test (UG) 2027" /></Field>
          <div className="grid grid-2">
            <Field label="Description"><textarea className="plain-text" value={form.description} onChange={(e) => set('description', e.target.value)} /></Field>
            <Field label="Eligibility summary" hint="Shown to candidates on the examination page"><textarea className="plain-text" value={form.eligibilitySummary} onChange={(e) => set('eligibilitySummary', e.target.value)} /></Field>
          </div>
          <Field label="Instructions for candidates"><textarea className="plain-text" value={form.instructions} onChange={(e) => set('instructions', e.target.value)} /></Field>
        </section>

        <section className="card form-section">
          <div className="form-section-head"><span className="form-step">2</span><div><h2>Application window and fee</h2><p className="muted small">Times are in your local time zone (IST).</p></div></div>
          <div className="grid grid-4">
            <Field label="Minimum qualification"><select value={form.requiredQualification} onChange={(e) => set('requiredQualification', e.target.value)}>
              <option value="CLASS_10">Class 10</option><option value="CLASS_12">Class 12</option><option value="GRADUATION">Graduation</option><option value="POST_GRADUATION">Post-graduation</option></select></Field>
            <Field label="Applications open"><input type="datetime-local" value={form.open} onChange={(e) => set('open', e.target.value)} required /></Field>
            <Field label="Applications close" error={form.close && form.open && form.close <= form.open ? 'Must be after the opening time' : undefined}><input type="datetime-local" value={form.close} onChange={(e) => set('close', e.target.value)} required /></Field>
            <Field label="Standard fee"><div className="input-prefix"><span>₹</span><input type="number" min="0" step="1" value={form.fee} onChange={(e) => set('fee', e.target.value)} required aria-label="Standard fee in rupees" /></div></Field>
          </div>
          <label className="switch-row"><input type="checkbox" checked={form.allowMultiple} onChange={(e) => set('allowMultiple', e.target.checked)} />
            <span><b>Allow multiple applications per candidate</b><br /><span className="small muted">Off for most examinations: one application per candidate per cycle.</span></span></label>
        </section>

        <section className="card form-section">
          <div className="form-section-head"><span className="form-step">3</span><div><h2>Languages and examination cities</h2><p className="muted small">Candidates choose one language and up to three cities.</p></div></div>
          <div className="field-label">Question-paper languages <span className="muted small">({langList.length} selected)</span></div>
          <div className="chip-picker">{LANGUAGES.map((l) => (
            <button type="button" key={l} className={`chip ${langList.includes(l) ? 'on' : ''}`} aria-pressed={langList.includes(l)}
              onClick={() => setLangs(langList.includes(l) ? langList.filter((x) => x !== l) : [...langList, l])}>{langList.includes(l) ? '✓ ' : ''}{l}</button>))}</div>
          {langList.length === 0 && <p className="field-msg">Select at least one language.</p>}

          <div className="field-label" style={{ marginTop: '1rem' }}>Examination cities <span className="muted small">({cities.filter((c) => c.active ?? true).length} active)</span></div>
          {cities.length === 0 ? <div className="empty-inline">No cities yet – add the cities where centres will be set up.</div> : (
            <div className="city-list">{cities.map((c, i) => (
              <div key={i} className={`city-row ${(c.active ?? true) ? '' : 'city-off'}`}>
                <input aria-label={`City ${i + 1}`} value={c.cityName} placeholder="City" disabled={!!c.id}
                  onChange={(e) => setCities(cities.map((x, j) => j === i ? { ...x, cityName: e.target.value } : x))} />
                <input aria-label={`State of city ${i + 1}`} value={c.stateName} placeholder="State"
                  onChange={(e) => setCities(cities.map((x, j) => j === i ? { ...x, stateName: e.target.value } : x))} />
                {c.id ? <label className="check small"><input aria-label={`City ${i + 1} active`} type="checkbox" checked={c.active ?? true}
                  onChange={(e) => setCities(cities.map((x, j) => j === i ? { ...x, active: e.target.checked } : x))} /><span>Active</span></label>
                  : <button type="button" className="btn btn-sm btn-secondary" aria-label={`Remove city ${i + 1}`} onClick={() => setCities(cities.filter((_, j) => j !== i))}>✕</button>}
              </div>))}</div>)}
          <button type="button" className="btn btn-sm btn-secondary" style={{ marginTop: '.5rem' }} onClick={() => setCities([...cities, { id: 0, cityName: '', stateName: '', active: true }])}>+ Add city</button>
          <p className="small muted">Saved cities are never deleted (applications may refer to them) – untick “Active” instead.</p>
        </section>

        <section className="card form-section">
          <div className="form-section-head"><span className="form-step">4</span><div><h2>Documents fetched from DigiLocker</h2><p className="muted small">Mandatory documents must be present; “if applicable” documents are requested only from candidates they apply to (e.g. category certificate for OBC/SC/ST/EWS).</p></div></div>
          <div className="doc-grid">{DOC_TYPES.map(([t, label]) => {
            const on = docs[t]?.on ?? false;
            const mandatory = docs[t]?.mandatory ?? true;
            return (
              <div key={t} className={`doc-card ${on ? 'on' : ''}`}>
                <label className="check"><input type="checkbox" checked={on} onChange={(e) => setDocs({ ...docs, [t]: { on: e.target.checked, mandatory } })} /><span><b>{label}</b></span></label>
                {on && <div className="segmented segmented-sm" role="radiogroup" aria-label={`${label} requirement`}>
                  <button type="button" role="radio" aria-checked={mandatory} className={mandatory ? 'on' : ''} onClick={() => setDocs({ ...docs, [t]: { on: true, mandatory: true } })}>Mandatory</button>
                  <button type="button" role="radio" aria-checked={!mandatory} className={!mandatory ? 'on' : ''} onClick={() => setDocs({ ...docs, [t]: { on: true, mandatory: false } })}>If applicable</button>
                </div>}
                {!on && <span className="small muted">Not requested</span>}
              </div>);
          })}</div>
        </section>

        <section className="card form-section">
          <div className="form-section-head"><span className="form-step">5</span><div><h2>Fee concessions</h2><p className="muted small">The most beneficial matching concession applies; the fee is always calculated on the server.</p></div></div>
          {fees.length === 0 ? <div className="empty-inline">No concessions – every candidate pays the standard fee.</div> : (
            <div className="table-wrap"><table className="fee-table"><thead><tr><th>Applies to</th><th>Concession</th><th>Shown to candidates as</th><th>Code</th><th /></tr></thead>
              <tbody>{fees.map((f, i) => {
                const upd = (patch: Partial<FeeRuleDto>) => setFees(fees.map((x, j) => j === i ? { ...x, ...patch } : x));
                return (
                  <tr key={i}>
                    <td><div className="row" style={{ flexWrap: 'nowrap' }}>
                      <select aria-label="Condition type" value={f.conditionType} onChange={(e) => upd({ conditionType: e.target.value, conditionValue: e.target.value === 'PWD' ? 'true' : e.target.value === 'GENDER' ? 'F' : 'SC' })}>
                        <option value="CATEGORY">Category</option><option value="GENDER">Gender</option><option value="PWD">PwD</option></select>
                      {f.conditionType === 'CATEGORY' && <select aria-label="Category" value={f.conditionValue} onChange={(e) => upd({ conditionValue: e.target.value })}>{['GEN', 'OBC', 'EWS', 'SC', 'ST'].map((c) => <option key={c}>{c}</option>)}</select>}
                      {f.conditionType === 'GENDER' && <select aria-label="Gender" value={f.conditionValue} onChange={(e) => upd({ conditionValue: e.target.value })}><option value="F">Female</option><option value="M">Male</option><option value="T">Transgender</option></select>}
                    </div></td>
                    <td><div className="row" style={{ flexWrap: 'nowrap' }}>
                      <select aria-label="Adjustment type" value={f.adjustmentType} onChange={(e) => upd({ adjustmentType: e.target.value, adjustmentValue: e.target.value === 'WAIVE' ? 0 : e.target.value === 'PERCENT_OFF' ? 50 : 50000 })}>
                        <option value="WAIVE">No fee</option><option value="PERCENT_OFF">% off</option><option value="FIXED_FEE">Fixed fee</option></select>
                      {f.adjustmentType === 'PERCENT_OFF' && <div className="input-suffix"><input aria-label="Percentage off" type="number" min="1" max="100" value={f.adjustmentValue} onChange={(e) => upd({ adjustmentValue: Number(e.target.value) })} /><span>%</span></div>}
                      {f.adjustmentType === 'FIXED_FEE' && <div className="input-prefix"><span>₹</span><input aria-label="Fixed fee in rupees" type="number" min="0" value={f.adjustmentValue / 100} onChange={(e) => upd({ adjustmentValue: Math.round(Number(e.target.value) * 100) })} /></div>}
                    </div></td>
                    <td><input aria-label="Concession description" value={f.description} onChange={(e) => upd({ description: e.target.value })} required /></td>
                    <td><input aria-label="Concession code" className="mono" value={f.ruleCode} onChange={(e) => upd({ ruleCode: e.target.value.toUpperCase().replace(/[^A-Z0-9_]/g, '') })} required style={{ width: 130 }} /></td>
                    <td><button type="button" className="btn btn-sm btn-secondary" aria-label="Remove concession" onClick={() => setFees(fees.filter((_, j) => j !== i))}>✕</button></td>
                  </tr>);
              })}</tbody></table></div>)}
          <div className="row" style={{ marginTop: '.6rem' }}>
            <span className="small muted">Add:</span>
            {CONCESSION_PRESETS.map((pr) => <button type="button" key={pr.ruleCode} className="btn btn-sm btn-secondary"
              disabled={fees.some((x) => x.ruleCode === pr.ruleCode)} onClick={() => setFees([...fees, { ...pr }])}>+ {pr.description}</button>)}
            <button type="button" className="btn btn-sm btn-secondary" onClick={() => setFees([...fees, { ruleCode: `RULE_${fees.length + 1}`, description: 'Concession', conditionType: 'CATEGORY', conditionValue: 'SC', adjustmentType: 'PERCENT_OFF', adjustmentValue: 50 }])}>+ Custom</button>
          </div>
        </section>

        <div className="save-bar">
          <span className="small muted">{isNew ? 'The examination is saved as a draft; publish it from the list once rules and cities are set.' : 'Changes apply to new applications; submitted ones are not affected.'}</span>
          <div className="row"><Link to="/admin/exams" className="btn btn-secondary">Cancel</Link>
            <button className="btn" disabled={busy || langList.length === 0}>{busy ? 'Saving…' : isNew ? 'Create examination' : 'Save changes'}</button></div>
        </div>
      </form>

      {exam && <PapersEditor key={exam.id} exam={exam} onSaved={(e, m) => { setExam(e); setMsg(m); setError(null); }} onError={setError} />}

      {exam && (
        <div className="card">
          <h2>Eligibility rules (versioned)</h2>
          <p className="muted small">Each save creates a new immutable version. Decisions already taken keep the version they used. Supported types: AGE, QUALIFICATION, MIN_PERCENTAGE, PASSING_YEAR, CATEGORY, ATTEMPT_LIMIT, DOCUMENT.</p>
          <table><thead><tr><th>Version</th><th>Created</th><th>By</th><th>Status</th><th /></tr></thead>
            <tbody>{versions.map((v) => (
              <tr key={v.id}><td>v{v.versionNo}</td><td className="small">{fmtDate(v.createdAt)}</td><td>{v.createdBy}</td>
                <td>{v.active ? <Badge value="APPROVED" label="Active" /> : <Badge value="NOT_STARTED" label="Inactive" />}</td>
                <td className="row"><button className="link small" onClick={() => setRulesJson(JSON.stringify(JSON.parse(v.rulesJson), null, 2))}>Load into editor</button>
                  {!v.active && <button className="btn btn-sm btn-secondary" onClick={() => activateVersion(v)}>Activate</button>}</td></tr>))}</tbody></table>
          <Field label="Rule package (JSON)"><textarea value={rulesJson} onChange={(e) => setRulesJson(e.target.value)} rows={14} /></Field>
          <div className="row">
            <label className="check"><input type="checkbox" checked={activate} onChange={(e) => setActivate(e.target.checked)} /><span>Activate immediately</span></label>
            <button className="btn" disabled={busy} onClick={addVersion}>Save as new version</button>
          </div>
        </div>
      )}
    </>
  );
}
