import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { api, downloadFile } from '../../api';
import { Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { useAction } from '../staff/common';

/* eslint-disable @typescript-eslint/no-explicit-any */

/** Candidate-to-centre allocation for one examination: preview → confirm, then manual changes and admit cards. */
export function AdminAllocation() {
  const exams = useLoad(() => api.get<any[]>('/api/admin/exams'));
  const centres = useLoad(() => api.get<any[]>('/api/admin/centres'));
  const [examId, setExamId] = useState<number | null>(null);
  const [ov, setOv] = useState<any>(null);
  const [run, setRun] = useState<any>(null);
  const [fallback, setFallback] = useState(true);
  const [tab, setTab] = useState<'allocations' | 'pending' | 'centres'>('allocations');
  const [q, setQ] = useState('');
  const [edit, setEdit] = useState<any>(null);   // { mode: 'reassign'|'cancel'|'assign', row }
  const a = useAction();

  const withShifts = (exams.data ?? []).filter((e: any) => (e.shifts ?? []).some((s: any) => s.active));
  useEffect(() => { if (examId == null && withShifts.length) setExamId(withShifts.find((e: any) => e.code === 'GATE-27')?.id ?? withShifts[0].id); }, [exams.data]);
  const load = () => examId != null && api.get<any>(`/api/admin/allocations/exams/${examId}`).then(setOv).catch(a.setError);
  useEffect(() => { setOv(null); setRun(null); load(); }, [examId]);

  if (exams.loading) return <Spinner />;
  if (exams.error) return <ErrorAlert error={exams.error} />;

  const preview = async () => { const r = await a.run(() => api.post<any>(`/api/admin/allocations/exams/${examId}/preview`, { useFallback: fallback })); if (r) setRun(r); };
  const confirm = async () => {
    const r = await a.run(() => api.post<any>(`/api/admin/allocations/runs/${run.runRef}/confirm`), 'Allocation confirmed – admit cards issued and candidates notified');
    if (r) { setRun(null); load(); } else { setRun(null); }
  };
  const discard = async () => { await a.run(() => api.post(`/api/admin/allocations/runs/${run.runRef}/discard`)); setRun(null); };
  const activeCentres = (centres.data ?? []).filter((c: any) => c.status === 'ACTIVE');
  const rows = (ov?.allocations ?? []).filter((l: any) => !q || `${l.candidateName} ${l.applicationNumber} ${l.centreName} ${l.city}`.toLowerCase().includes(q.toLowerCase()));

  return (
    <>
      <h1>Centre allocation</h1>
      <p className="muted">Allots submitted candidates to active centres by their city preferences: preferred cities in order, then the centre with most free seats, then the earliest shift with a free seat.</p>
      <div className="ops-toolbar">
        <label className="ops-pick"><span>Examination</span>
          <select aria-label="Examination" value={examId ?? ''} onChange={(e) => setExamId(Number(e.target.value))}>
            {withShifts.map((e: any) => <option key={e.id} value={e.id}>{e.code} – {e.name}</option>)}
          </select></label>
        {ov && <div className="ops-pick"><span>Shifts</span><div className="shift-chips">{ov.shifts.map((s: any) => <span key={s.id}><b>{s.code}</b> {fmtDate(s.startsAt)}</span>)}</div></div>}
      </div>
      {withShifts.length === 0 && <Empty title="No examination has shifts scheduled">Schedule shifts on the examination first.</Empty>}
      {a.feedback}
      {ov && <>
        <div className="stat-row">
          <div className="stat-tile"><span className="stat-num">{ov.submitted}</span><span className="stat-txt">Submitted applications</span></div>
          <div className="stat-tile tone-green"><span className="stat-num">{ov.allocated}</span><span className="stat-txt">Allotted ({ov.firstPreference} first choice)</span></div>
          <div className="stat-tile tone-amber"><span className="stat-num">{ov.pending}</span><span className="stat-txt">Pending queue</span></div>
          <div className="stat-tile tone-blue"><span className="stat-num">{ov.needsAttention}</span><span className="stat-txt">Need attention</span></div>
        </div>

        <div className="card run-card">
          <div className="run-head">
            <div><h2>Run allocation</h2>
              <p className="small muted">{ov.submitted - ov.allocated - ov.pending > 0
                ? `${ov.submitted - ov.allocated - ov.pending} submitted candidate(s) are waiting for a centre. The preview reserves nothing; confirming it issues admit cards.`
                : 'Every submitted candidate already has a centre or is in the pending queue. New applications will appear here.'}</p></div>
            <div className="run-actions">
              <label className="small"><input type="checkbox" checked={fallback} onChange={(e) => setFallback(e.target.checked)} /> Use the nearest city if all preferred cities are full</label>
              <button className="btn" disabled={a.busy} onClick={preview}>Generate preview</button>
            </div>
          </div>
          {run && <RunPreview run={run} busy={a.busy} onConfirm={confirm} onDiscard={discard} />}
        </div>

        <div className="toolbar" style={{ marginTop: '1rem' }}>
          <div className="segmented">
            <button className={tab === 'allocations' ? 'on' : ''} onClick={() => setTab('allocations')}>Allotted ({ov.allocated})</button>
            <button className={tab === 'pending' ? 'on' : ''} onClick={() => setTab('pending')}>Pending ({ov.pending})</button>
            <button className={tab === 'centres' ? 'on' : ''} onClick={() => setTab('centres')}>Centre utilisation</button>
          </div>
          <div className="row nowrap-row">
            {tab === 'allocations' && <input className="search" type="search" placeholder="Search candidate, centre, city" aria-label="Search allocations" value={q} onChange={(e) => setQ(e.target.value)} />}
            <button className="btn btn-secondary nowrap" onClick={() => downloadFile(`/api/admin/allocations/exams/${examId}/export.csv`, `allocations-${ov.examCode}.csv`)}>Export CSV</button>
          </div>
        </div>

        {tab === 'allocations' && (rows.length === 0 ? <Empty title="Nobody allotted yet">Generate and confirm a preview.</Empty> : (
          <div className="card table-wrap alloc-table"><table><thead><tr><th>Candidate</th><th>Centre</th><th>Shift · seat</th><th>Choice</th><th>Admit card</th><th /></tr></thead>
            <tbody>{rows.map((l: any) => <tr key={l.id}>
              <td><b>{l.candidateName}</b><div className="small muted mono">{l.applicationNumber}</div></td>
              <td><div className="clamp1" title={l.centreName}>{l.centreName}</div><div className="small muted">{l.centreCode} · {l.city}</div>{l.attention && <div className="small error-text">⚠ {l.attention}</div>}</td>
              <td className="nowrap"><span className="mono small">{l.seat}</span><div className="small muted">{l.shiftCode} · {fmtDate(l.startsAt)}</div></td>
              <td className="nowrap">{l.preferenceRank ? <span className="small">#{l.preferenceRank}</span> : <span className="muted small">outside</span>} <Badge value={l.method} /></td>
              <td className="nowrap">{l.cardNo ? <button className="link small mono" title="Download admit card PDF" onClick={() => downloadFile(`/api/admin/admit-cards/${l.cardNo}/pdf`, `admit-card-${l.cardNo}.pdf`)}>{l.cardNo}</button> : '—'}</td>
              <td className="nowrap row-actions"><button className="link small" onClick={() => setEdit({ mode: 'reassign', row: l })}>Reassign</button>
                <button className="link small danger-text" onClick={() => setEdit({ mode: 'cancel', row: l })}>Cancel</button></td>
            </tr>)}</tbody></table></div>))}

        {tab === 'pending' && (ov.pendingQueue.length === 0 ? <Empty title="Nobody is waiting" /> : (
          <div className="card table-wrap"><table><thead><tr><th>Candidate</th><th>Preferred cities</th><th>Reason</th><th>Since</th><th /></tr></thead>
            <tbody>{ov.pendingQueue.map((p: any) => <tr key={p.id}>
              <td><b>{p.candidateName}</b><div className="small muted mono">{p.applicationNumber}</div></td>
              <td className="small">{p.preferredCities.join(' → ') || '—'}</td>
              <td className="small"><Badge value={p.reasonCode} /><div className="muted">{p.reason}</div></td>
              <td className="small">{fmtDate(p.createdAt)}</td>
              <td><button className="btn btn-sm" onClick={() => setEdit({ mode: 'assign', row: p })}>Assign centre</button></td>
            </tr>)}</tbody></table></div>))}

        {tab === 'centres' && <div className="card table-wrap"><table><thead><tr><th>Centre</th><th>City</th><th>Seats × shifts</th><th>Allotted</th><th>Utilisation</th></tr></thead>
          <tbody>{ov.centres.map((c: any) => <tr key={c.centreId}>
            <td><Link to={`/admin/centres/${c.centreId}`}>{c.name}</Link><div className="small muted">{c.centreCode} {c.status !== 'ACTIVE' && <Badge value={c.status} />}</div></td>
            <td>{c.city}</td><td>{c.capacityPerShift} × {c.shifts}</td><td><b>{c.allocated}</b></td>
            <td style={{ minWidth: 140 }}><div className="meter"><span style={{ width: `${Math.min(100, c.utilisationPercent)}%` }} /></div><span className="small">{c.utilisationPercent}%</span></td>
          </tr>)}</tbody></table></div>}
      </>}
      {edit && ov && <ChangeDialog edit={edit} centres={activeCentres} shifts={ov.shifts} onClose={() => setEdit(null)} onDone={(m) => { setEdit(null); a.setMsg(m); load(); }} />}
    </>
  );
}

function RunPreview({ run, busy, onConfirm, onDiscard }: { run: any; busy: boolean; onConfirm: () => void; onDiscard: () => void }) {
  const [show, setShow] = useState<'ALL' | 'PENDING' | 'FALLBACK'>('ALL');
  const s = run.summary;
  const lines = run.lines.filter((l: any) => show === 'ALL' || l.outcome === show);
  return (
    <div className="preview-box">
      <div className="card-head"><div><b>Preview {run.runRef}</b> <span className="muted small">· {fmtDate(run.createdAt)}</span></div>
        <div className="row"><button className="btn btn-secondary" disabled={busy} onClick={onDiscard}>{s.candidates > 0 ? 'Discard' : 'Close'}</button>
          {s.candidates > 0 && <button className="btn btn-success" disabled={busy} onClick={onConfirm}>Confirm and issue admit cards</button>}</div></div>
      <div className="chips small">
        <span><b>{s.candidates}</b> candidates</span><span><b>{s.allocated}</b> in a preferred city ({s.firstPreference} first choice)</span>
        <span><b>{s.fallback}</b> nearest city</span><span><b>{s.pending}</b> pending</span>
      </div>
      {s.candidates === 0 ? <p className="muted small" style={{ margin: 0 }}>Nothing to allocate: everyone with a submitted application already has a centre.</p> : <>
        <div className="segmented" style={{ margin: '.5rem 0' }}>{(['ALL', 'FALLBACK', 'PENDING'] as const).map((k) => <button key={k} className={show === k ? 'on' : ''} onClick={() => setShow(k)}>{k.toLowerCase()}</button>)}</div>
        <div className="table-wrap" style={{ maxHeight: 360, overflow: 'auto' }}><table><thead><tr><th>Candidate</th><th>Result</th><th>Centre</th><th>Shift / seat</th><th>Why</th></tr></thead>
          <tbody>{lines.map((l: any) => <tr key={l.applicationId}>
            <td>{l.candidateName}<div className="small muted mono">{l.applicationNumber}</div></td>
            <td><Badge value={l.outcome} /></td>
            <td className="small">{l.centreName ? <>{l.centreName}<div className="muted">{l.city}</div></> : '—'}</td>
            <td className="small mono">{l.shiftCode ? `${l.shiftCode} · ${l.labCode}-${String(l.seatNo).padStart(3, '0')}` : '—'}</td>
            <td className="small muted">{l.reason}</td></tr>)}</tbody></table></div>
      </>}
    </div>
  );
}

function ChangeDialog({ edit, centres, shifts, onClose, onDone }: { edit: any; centres: any[]; shifts: any[]; onClose: () => void; onDone: (msg: string) => void }) {
  const [centreId, setCentreId] = useState<string>('');
  const [shiftId, setShiftId] = useState<string>('');
  const [reason, setReason] = useState('');
  const a = useAction();
  const r = edit.row;
  const submit = async () => {
    const body = { centreId: Number(centreId), shiftId: shiftId ? Number(shiftId) : null, reason };
    const res = edit.mode === 'cancel' ? await a.run(() => api.post(`/api/admin/allocations/${r.id}/cancel`, { reason }))
      : edit.mode === 'reassign' ? await a.run(() => api.post(`/api/admin/allocations/${r.id}/reassign`, body))
        : await a.run(() => api.post('/api/admin/allocations/manual', { ...body, applicationId: r.applicationId }));
    if (res) onDone(edit.mode === 'cancel' ? 'Allocation cancelled – admit card revoked, candidate moved to the pending queue'
      : 'Centre assigned – a new admit card was issued and the candidate notified');
  };
  const title = edit.mode === 'cancel' ? 'Cancel allocation' : edit.mode === 'reassign' ? 'Reassign centre' : 'Assign centre';
  return (
    <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label={title} onClick={onClose}>
      <div className="modal card" onClick={(e) => e.stopPropagation()}>
        <h2>{title}</h2>
        <p className="small"><b>{r.candidateName}</b> · <span className="mono">{r.applicationNumber}</span>{r.centreName && <> · now at {r.centreName}, {r.city}</>}</p>
        {r.preferredCities && <p className="small muted">Preferred: {r.preferredCities.join(' → ')}</p>}
        {a.feedback}
        {edit.mode !== 'cancel' && <>
          <Field label="Centre"><select value={centreId} onChange={(e) => setCentreId(e.target.value)}>
            <option value="">Choose a centre…</option>
            {centres.map((c) => <option key={c.id} value={c.id}>{c.city} – {c.name} ({c.centreCode})</option>)}</select></Field>
          <Field label="Shift" hint="Leave as ‘any’ to take the earliest shift with a free seat"><select value={shiftId} onChange={(e) => setShiftId(e.target.value)}>
            <option value="">Any shift</option>{shifts.map((s) => <option key={s.id} value={s.id}>{s.code} – {fmtDate(s.startsAt)}</option>)}</select></Field>
        </>}
        <Field label="Reason" hint="Recorded in the audit trail"><input value={reason} onChange={(e) => setReason(e.target.value)} /></Field>
        <div className="row"><button className="btn btn-secondary" onClick={onClose}>Close</button>
          <button className={`btn ${edit.mode === 'cancel' ? 'btn-danger' : ''}`} disabled={a.busy || !reason.trim() || (edit.mode !== 'cancel' && !centreId)} onClick={submit}>{title}</button></div>
      </div>
    </div>
  );
}
