import { Fragment, useCallback, useEffect, useState } from 'react';
import { api } from '../../api';
import { Badge, Empty, ErrorAlert, Field, Spinner, fmtDate, useLoad } from '../../components/ui';
import { useAction } from '../staff/common';

/* eslint-disable @typescript-eslint/no-explicit-any */

const STATUS_LABEL: Record<string, string> = { NOT_CHECKED_IN: 'Not checked in', NOT_STARTED: 'Checked in', READY: 'Ready', IN_PROGRESS: 'In progress', INTERRUPTED: 'Interrupted', SUBMITTED: 'Submitted' };
const left = (s?: number | null) => (s == null ? '—' : `${Math.floor(s / 60)}m ${String(s % 60).padStart(2, '0')}s`);

/** Invigilator dashboard for one centre: gate check-in, live sessions, warnings and incidents. */
export function CentreOps() {
  const meta = useLoad(() => api.get<any>('/api/admin/cbt/centres'));
  const [centre, setCentre] = useState('');
  const [exam, setExam] = useState('');
  const [d, setD] = useState<any>(null);
  const [error, setError] = useState<unknown>(null);
  const [openRow, setOpenRow] = useState<string | null>(null);
  const a = useAction();

  useEffect(() => { if (!centre && meta.data?.centres?.length) setCentre(meta.data.centres[0].centreCode); }, [meta.data]);
  const load = useCallback(() => {
    if (!centre) return;
    api.get<any>(`/api/admin/cbt/centres/${centre}/dashboard${exam ? `?exam=${encodeURIComponent(exam)}` : ''}`)
      .then((x) => { setD(x); setError(null); if (!exam && x.exams.length) setExam(x.exams[0]); }).catch(setError);
  }, [centre, exam]);
  useEffect(() => { setD(null); load(); const t = setInterval(load, 5000); return () => clearInterval(t); }, [load]);

  if (meta.loading) return <Spinner />;
  if (meta.error) return <ErrorAlert error={meta.error} />;
  if (!meta.data.centres.length) return <Empty title="No centre assigned">Ask an administrator to assign you to a centre.</Empty>;

  return (
    <>
      <h1>Centre operations</h1>
      <p className="muted">Gate check-in and live monitoring. Answers and answer keys are never shown here.</p>
      <div className="ops-toolbar">
        <label className="ops-pick"><span>Centre</span>
          <select aria-label="Centre" value={centre} onChange={(e) => { setCentre(e.target.value); setExam(''); }}>
            {meta.data.centres.map((c: any) => <option key={c.centreCode} value={c.centreCode}>{c.centreCode} – {c.name}</option>)}</select></label>
        <label className="ops-pick"><span>Examination</span>
          {d && d.exams.length > 0
            ? <select aria-label="Examination" value={exam} onChange={(e) => setExam(e.target.value)}>{d.exams.map((x: string) => <option key={x}>{x}</option>)}</select>
            : <select aria-label="Examination" disabled><option>{d ? 'No examinations at this centre' : 'Loading…'}</option></select>}</label>
      </div>
      {a.feedback}
      <ErrorAlert error={error} />
      {!d ? <Spinner /> : <>
        <div className="stat-row">
          <div className="stat-tile"><span className="stat-num">{d.counts.expected}</span><span className="stat-txt">Expected</span></div>
          <div className="stat-tile tone-blue"><span className="stat-num">{d.counts.checkedIn}</span><span className="stat-txt">Checked in</span></div>
          <div className="stat-tile tone-amber"><span className="stat-num">{d.counts.inProgress}</span><span className="stat-txt">Writing now</span></div>
          <div className="stat-tile tone-green"><span className="stat-num">{d.counts.submitted}</span><span className="stat-txt">Submitted</span></div>
        </div>
        <div className="card edge-status">
          <div><b>Edge server {d.centreCode}</b> · {d.city}
            <div className="small muted">Internet link: {d.cloudLinkUp ? <span className="ok-text">up</span> : <span className="error-text">down</span>} · last sync {fmtDate(d.lastSyncAt)} · waiting to upload: {d.pendingEvents} answers, {d.pendingSubmissions} submissions{d.lastSyncError && !d.cloudLinkUp ? ` · ${d.lastSyncError}` : ''}</div></div>
          {meta.data.devControls && <button className="btn btn-secondary btn-sm" disabled={a.busy} onClick={async () => {
            await a.run(() => api.post(`/api/admin/cbt/centres/${centre}/link`, { up: !d.cloudLinkUp }), d.cloudLinkUp ? 'Internet link cut (simulation)' : 'Internet link restored – pending data uploaded');
            load();
          }}>{d.cloudLinkUp ? 'Simulate internet outage' : 'Restore internet link'}</button>}
        </div>
        <div className="ops-pair">
          <CheckIn centre={centre} onDone={load} recent={d.candidates.filter((r: any) => r.checkedIn).sort((x: any, y: any) => String(y.checkedInAt).localeCompare(String(x.checkedInAt))).slice(0, 4)} />
          <Incidents centre={centre} d={d} onDone={load} />
        </div>
        <h2>Candidates</h2>
        {d.candidates.length === 0 ? <Empty title="No candidates allotted to this centre" /> : (
          <div className="card table-wrap"><table><thead><tr><th>Seat</th><th>Candidate</th><th>Shift</th><th>Attendance</th><th>Session</th><th>Time left</th><th>Saved</th><th>Upload</th><th>Warnings</th></tr></thead>
            <tbody>{d.candidates.map((r: any) => { const ws = d.warnings.filter((w: any) => w.sessionRef === r.sessionRef); const open = openRow === r.sessionRef; return <Fragment key={r.admitCardNo + r.seat}><tr className={open ? 'row-open' : ''}>
              <td className="mono small nowrap">{r.seat}</td>
              <td><b>{r.candidateName}</b><div className="small muted mono">{r.neid} · {r.admitCardNo}</div></td>
              <td className="small nowrap">{r.shiftCode}<div className="muted">{fmtDate(r.shiftStartsAt)}</div></td>
              <td className="small">{r.checkedIn ? <>{fmtDate(r.checkedInAt)}{r.late && <> <Badge value="PENDING" label="late" /></>}</> : <span className="muted">absent</span>}</td>
              <td><Badge value={r.status === 'INTERRUPTED' ? 'FAILED' : r.status === 'NOT_STARTED' ? 'ACTIVE' : r.status} label={STATUS_LABEL[r.status] ?? r.status} />
                {r.submittedAt && <div className="small muted">{r.submitMode === 'AUTO' ? 'auto' : 'manual'} {fmtDate(r.submittedAt)}</div>}</td>
              <td className="small nowrap">{left(r.remainingSeconds)}</td>
              <td className="small">{r.checkedIn ? `${r.answered} answers` : '—'}{r.lastSavedAt && <div className="muted">{fmtDate(r.lastSavedAt)}</div>}</td>
              <td className="small">{!r.checkedIn ? '—' : r.cloudStatus === 'SYNCED' ? 'national ✓' : r.pendingSync ? `${r.pendingSync} waiting` : r.cloudStatus === 'PENDING' ? 'submission waiting' : 'up to date'}</td>
              <td>{r.warnings > 0
                ? <button className="warn-toggle" aria-expanded={open} onClick={() => setOpenRow(open ? null : r.sessionRef)}>{r.warnings} <span aria-hidden>{open ? '▴' : '▾'}</span></button>
                : <span className="muted small">0</span>}</td>
            </tr>
            {open && <tr className="warn-row"><td colSpan={9}>
              <div className="warn-panel">
                <div className="small muted">Activity warnings for {r.candidateName} – kept for review; a warning is not evidence of malpractice and never stops the examination.</div>
                <ul className="warn-list">{ws.map((w: any) => <li key={w.id}>
                  <span className="mono small">{new Date(w.at).toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit', second: '2-digit' })}</span>
                  <Badge value={w.source === 'INVIGILATOR' ? 'FAILED' : 'PENDING'} label={w.type.replace(/_/g, ' ').toLowerCase()} />
                  <span className="small">{w.description}</span></li>)}</ul>
              </div></td></tr>}
            </Fragment>; })}</tbody></table></div>)}
      </>}
    </>
  );
}

function CheckIn({ centre, onDone, recent }: { centre: string; onDone: () => void; recent: any[] }) {
  const [card, setCard] = useState('');
  const [look, setLook] = useState<any>(null);
  const [method, setMethod] = useState('BIOMETRIC_MOCK');
  const [confirmed, setConfirmed] = useState(false);
  const [last4, setLast4] = useState('');
  const a = useAction();
  const reset = () => { setCard(''); setLook(null); setConfirmed(false); setLast4(''); setMethod('BIOMETRIC_MOCK'); };
  const verify = async () => { a.setMsg(null); const r = await a.run(() => api.post<any>('/api/admin/cbt/checkin/lookup', { admitCard: card, centreCode: centre })); if (r) { setLook(r); setConfirmed(false); } };
  const ready = confirmed && (method !== 'PHOTO_ID_VISUAL' || last4.length === 4);
  const tone = !look ? '' : look.verdict === 'OK' ? '' : look.verdict === 'ALREADY_CHECKED_IN' ? 'done' : 'blocked';
  return (
    <div className="card ops-card">
      <div className="ops-panel-head"><h2>Gate check-in</h2><span className="small muted">{centre}</span></div>
      {a.feedback}
      <label className="field-label" htmlFor="admit-card">Admit card</label>
      <form className="scan-row" onSubmit={(e) => { e.preventDefault(); if (card.trim()) verify(); }}>
        <input id="admit-card" value={card} autoComplete="off" onChange={(e) => { setCard(e.target.value); setLook(null); }} placeholder="Scan QR or type ADM-…" />
        <button className="btn" type="submit" disabled={!card.trim() || a.busy}>Verify</button>
      </form>
      <div className="small muted" style={{ marginTop: '.35rem' }}>Scan the QR code on the admit card, paste its link, or type the card number.</div>

      {look && <div className={`checkin-result ${tone}`}>
        <div className="checkin-result-head">
          <div className="who">{look.seat.candidateName}<small>{look.seat.neid} · {look.seat.admitCardNo}</small></div>
          <div className="seat-tile"><div className="lbl">Seat</div><div className="seat">{look.seat.seatLabel}</div></div>
        </div>
        <div className="checkin-result-body">
          <div className="checkin-facts">
            <div><div className="lbl">Examination</div>{look.seat.examCode}</div>
            <div><div className="lbl">Shift</div>{look.seat.shiftCode} · {fmtDate(look.seat.shiftStartsAt)}</div>
            <div><div className="lbl">Centre</div>{look.seat.centreCode}</div>
            <div><div className="lbl">Lab</div>{look.seat.labCode}</div>
          </div>
          <div className={`checkin-note ${look.verdict === 'OK' ? (look.late ? '' : 'ok') : look.verdict === 'ALREADY_CHECKED_IN' ? 'ok' : 'bad'}`}>
            {look.verdict === 'OK' ? (look.late ? '⚠ Late arrival – entry is still open. Attendance will be marked late.' : '✓ Admit card valid for this centre and shift.')
              : look.verdict === 'ALREADY_CHECKED_IN' ? `Already checked in – ${fmtDate(look.checkedInAt)}.` : `✕ ${look.message}`}
          </div>
          {look.verdict === 'OK' && <>
            <div>
              <div className="field-label">Identity check</div>
              <div className="id-methods" role="radiogroup" aria-label="Identity check">
                <label className={`id-method ${method === 'BIOMETRIC_MOCK' ? 'on' : ''}`}>
                  <input type="radio" name="idm" checked={method === 'BIOMETRIC_MOCK'} onChange={() => setMethod('BIOMETRIC_MOCK')} />
                  <div><b>Biometric</b><span>Fingerprint / face match (simulated)</span></div></label>
                <label className={`id-method ${method === 'PHOTO_ID_VISUAL' ? 'on' : ''}`}>
                  <input type="radio" name="idm" checked={method === 'PHOTO_ID_VISUAL'} onChange={() => setMethod('PHOTO_ID_VISUAL')} />
                  <div><b>Photo ID</b><span>Compare face with an original ID</span></div></label>
              </div>
            </div>
            {method === 'PHOTO_ID_VISUAL' && <Field label="Last 4 characters of the photo ID">
              <input value={last4} maxLength={4} style={{ maxWidth: '10rem', fontFamily: 'ui-monospace, monospace', letterSpacing: '.15em' }}
                onChange={(e) => setLast4(e.target.value.toUpperCase().replace(/[^0-9A-Z]/g, ''))} /></Field>}
            <label className="confirm-line"><input type="checkbox" checked={confirmed} onChange={(e) => setConfirmed(e.target.checked)} />
              <span>The candidate matches the admit card and the identity document</span></label>
          </>}
          <div className="checkin-actions">
            <button className="btn btn-secondary" onClick={reset}>{look.verdict === 'OK' ? 'Cancel' : 'Next candidate'}</button>
            {look.verdict === 'OK' && <button className="btn btn-success" disabled={!ready || a.busy} onClick={async () => {
              const r = await a.run(() => api.post<any>('/api/admin/cbt/checkin', { admitCard: card, centreCode: centre, identityMethod: method, identityConfirmed: confirmed, idLast4: last4 || null }),
                `Checked in ${look.seat.candidateName} – seat ${look.seat.seatLabel}${look.late ? ' (late)' : ''}`);
              if (r) { reset(); onDone(); }
            }}>Record attendance</button>}
          </div>
        </div>
      </div>}
      {!look && <div className="ops-recent">
        <div className="ops-recent-head">Recent check-ins</div>
        {recent.length === 0 ? <div className="small muted">No one checked in yet for this examination.</div> : <ul>{recent.map((r: any) => <li key={r.sessionRef}>
          <span className="mono small">{r.seat}</span><span className="small">{r.candidateName}</span>
          <span className="small muted">{new Date(r.checkedInAt).toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit' })}{r.late ? ' · late' : ''}</span></li>)}</ul>}
      </div>}
    </div>
  );
}

function Incidents({ centre, d, onDone }: { centre: string; d: any; onDone: () => void }) {
  const [kind, setKind] = useState('INCIDENT');
  const [sessionRef, setSessionRef] = useState('');
  const [text, setText] = useState('');
  const a = useAction();
  const sessions = d.candidates.filter((r: any) => r.sessionRef);
  return (
    <div className="card ops-card"><div className="ops-panel-head"><h2>Incidents and assistance</h2><span className="small muted">{centre}</span></div>
      {a.feedback}
      <div className="ops-two">
        <label className="field-label">Type
          <select value={kind} onChange={(e) => setKind(e.target.value)}>
            <option value="INCIDENT">Incident (adds a warning)</option><option value="TECHNICAL">Technical problem</option><option value="ASSISTANCE">Request assistance</option></select></label>
        <label className="field-label">Candidate
          <select value={sessionRef} onChange={(e) => setSessionRef(e.target.value)}><option value="">Whole centre</option>
            {sessions.map((r: any) => <option key={r.sessionRef} value={r.sessionRef}>{r.seat} – {r.candidateName}</option>)}</select></label>
      </div>
      <div className="scan-row" style={{ marginTop: '.6rem' }}>
        <input value={text} placeholder="What happened?" aria-label="What happened" onChange={(e) => setText(e.target.value)} />
        <button className="btn" disabled={!text.trim() || a.busy} onClick={async () => {
          const r = await a.run(() => api.post('/api/admin/cbt/incidents', { centreCode: centre, sessionRef: sessionRef || null, kind, description: text }), 'Reported');
          if (r) { setText(''); onDone(); }
        }}>Report</button>
      </div>
      <div className="ops-recent">
        <div className="ops-recent-head">Recent reports</div>
        {d.incidents.length === 0 ? <div className="small muted">Nothing reported at this centre.</div> : <ul>{d.incidents.slice(0, 4).map((i: any) => <li key={i.id}>
          <Badge value={i.status === 'OPEN' ? 'PENDING' : 'APPROVED'} label={i.kind.toLowerCase()} />
          <span className="small">{i.description}{i.candidateName && <span className="muted"> – {i.candidateName}</span>}</span>
          {i.status === 'OPEN' ? <button className="link small" onClick={async () => {
            const res = window.prompt('How was it resolved?');
            if (res) { await a.run(() => api.post(`/api/admin/cbt/incidents/${i.id}/resolve`, { resolution: res }), 'Resolved'); onDone(); }
          }}>Resolve</button> : <span className="small muted">resolved</span>}</li>)}</ul>}
      </div>
    </div>
  );
}

/** Administrator: delivery rules, edge servers, papers held at centres, submissions and SA4 handoff. */
export function DeliveryAdmin() {
  const [ov, setOv] = useState<any>(null);
  const subs = useLoad(() => api.get<any[]>('/api/admin/cbt/national/submissions'));
  const meta = useLoad(() => api.get<any>('/api/admin/cbt/centres'));
  const [edit, setEdit] = useState<any>(null);
  const [drill, setDrill] = useState<any>(null);
  const a = useAction();
  const load = useCallback(() => { api.get<any>('/api/admin/cbt/overview').then(setOv).catch(a.setError); subs.reload?.(); }, []); // eslint-disable-line react-hooks/exhaustive-deps
  useEffect(() => { load(); const t = setInterval(load, 10000); return () => clearInterval(t); }, [load]);
  if (!ov) return a.error ? <ErrorAlert error={a.error} /> : <Spinner />;
  return (
    <>
      <div className="card-head"><div><h1>Exam delivery</h1><p className="muted">Computer-based delivery across centres: rules per examination, centre edge servers, encrypted papers held, and uploads to the national server and SA4.</p></div>
        <button className="btn btn-secondary" disabled={a.busy} onClick={async () => { await a.run(() => api.post('/api/admin/cbt/sync'), 'Synchronisation run'); load(); }}>Synchronise now</button></div>
      {a.feedback}
      <div className="stat-row">
        <div className="stat-tile"><span className="stat-num">{ov.centres.length}</span><span className="stat-txt">Edge servers</span></div>
        <div className="stat-tile tone-red"><span className="stat-num">{ov.centres.filter((c: any) => !c.cloudLinkUp).length}</span><span className="stat-txt">Offline</span></div>
        <div className="stat-tile tone-amber"><span className="stat-num">{ov.pendingEvents}</span><span className="stat-txt">Answers waiting to upload</span></div>
        <div className="stat-tile tone-amber"><span className="stat-num">{ov.pendingSubmissions}</span><span className="stat-txt">Submissions waiting</span></div>
      </div>

      {meta.data?.devControls && <div className="card"><div className="card-head"><div><h2>Practice drill <span className="small muted">development only</span></h2>
        <p className="small muted">Creates a short exam for Ananya and Vikram at a Delhi centre, starting in about 4 minutes, with a paper sealed and released through the paper vault. Log in as <span className="mono">invigilator</span> to check them in.</p></div>
        <button className="btn" disabled={a.busy} onClick={async () => { const r = await a.run(() => api.post<any>('/api/admin/cbt/dev/drill', { startsInMinutes: 3, durationMinutes: 20 }), 'Practice drill created'); if (r) { setDrill(r); load(); } }}>Start a practice drill</button></div>
        {drill && <p className="small">Drill <b className="mono">{drill.examCode}</b> starts {fmtDate(drill.startsAt)} for {drill.durationMinutes} minutes; key release {fmtDate(drill.keyReleaseAt)}; {drill.allocated} candidates allotted; {drill.bundles} encrypted bundle(s) delivered to the centres.</p>}
      </div>}

      <h2>Examinations</h2>
      <div className="card table-wrap"><table className="exam-rules"><thead><tr><th>Exam</th><th>Shifts</th><th>Delivery rules</th><th>Sessions</th><th /></tr></thead>
        <tbody>{ov.exams.map((e: any) => <tr key={e.examCode}>
          <td><b className="mono">{e.examCode}</b><div className="small muted clamp1" title={e.examName}>{e.examName}</div></td>
          <td className="small nowrap">{e.shifts.map((sh: any) => <div key={sh.code}><span className="mono muted">{sh.code}</span> {fmtDate(sh.startsAt)}</div>)}</td>
          <td><div className="rule-chips">
            <span title="Check-in opens this long before the shift">Check-in <b>{e.rules.reportingOpensMinutes} min</b> before</span>
            <span title="Entry and start close this long after the shift starts">Late entry <b>{e.rules.lateEntryMinutes} min</b></span>
            <span className={e.rules.proctoringEnabled ? '' : 'off'}>Proctoring <b>{e.rules.proctoringEnabled ? 'on' : 'off'}</b></span>
          </div></td>
          <td className="small">{Object.entries(e.sessions).length ? Object.entries(e.sessions).map(([k, v]) => <div key={k}>{String(v)} {k.toLowerCase().replace('_', ' ')}</div>) : <span className="muted">—</span>}</td>
          <td className="nowrap"><button className="btn btn-secondary btn-sm" onClick={() => setEdit({ examCode: e.examCode, examName: e.examName, ...e.rules })}>Edit rules</button></td>
        </tr>)}</tbody></table></div>
      {edit && <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Delivery rules" onClick={() => setEdit(null)}>
        <div className="modal card" onClick={(x) => x.stopPropagation()}>
          <h2>Delivery rules</h2>
          <p className="small muted"><span className="mono">{edit.examCode}</span> · {edit.examName}</p>
          <Field label="Check-in opens" hint="How long before the shift the gate opens (0–360)">
            <div className="unit-input"><input type="number" min={0} max={360} value={edit.reportingOpensMinutes} onChange={(x) => setEdit({ ...edit, reportingOpensMinutes: Number(x.target.value) })} /><span>min before start</span></div></Field>
          <Field label="Late entry allowed" hint="Check-in and starting the exam close this long after the shift starts (0–120)">
            <div className="unit-input"><input type="number" min={0} max={120} value={edit.lateEntryMinutes} onChange={(x) => setEdit({ ...edit, lateEntryMinutes: Number(x.target.value) })} /><span>min after start</span></div></Field>
          <label className="confirm-line"><input type="checkbox" checked={edit.proctoringEnabled} onChange={(x) => setEdit({ ...edit, proctoringEnabled: x.target.checked })} />
            <span><b>Record activity warnings</b><br /><span className="small muted">Tab switches and leaving full screen are logged for the invigilator.</span></span></label>
          <div className="checkin-actions" style={{ marginTop: '1rem' }}>
            <button className="btn btn-secondary" onClick={() => setEdit(null)}>Cancel</button>
            <button className="btn" disabled={a.busy} onClick={async () => {
              const r = await a.run(() => api.put(`/api/admin/cbt/exams/${edit.examCode}/rules`, { reportingOpensMinutes: edit.reportingOpensMinutes, lateEntryMinutes: edit.lateEntryMinutes, proctoringEnabled: edit.proctoringEnabled }), `Rules saved for ${edit.examCode}`);
              if (r) { setEdit(null); load(); }
            }}>Save rules</button>
          </div>
        </div>
      </div>}

      <h2>Centre edge servers</h2>
      <div className="card table-wrap"><table><thead><tr><th>Centre</th><th>Internet link</th><th>Last sync</th><th>Sessions</th><th>Waiting to upload</th></tr></thead>
        <tbody>{ov.centres.map((c: any) => <tr key={c.centreCode}><td><b>{c.centreCode}</b><div className="small muted">{c.name}, {c.city}</div></td>
          <td><Badge value={c.cloudLinkUp ? 'ACTIVE' : 'FAILED'} label={c.cloudLinkUp ? 'up' : 'down'} /></td><td className="small">{fmtDate(c.lastSyncAt)}{c.lastSyncError && <div className="error-text">{c.lastSyncError}</div>}</td>
          <td>{c.sessions}</td><td className="small">{c.pendingEvents} answers, {c.pendingSubmissions} submissions</td></tr>)}</tbody></table></div>

      <h2>Encrypted papers at centres</h2>
      {ov.bundles.length === 0 ? <Empty title="No papers received yet">Papers arrive from the paper vault when a key ceremony is scheduled and dispatched.</Empty> : (
        <div className="card table-wrap"><table><thead><tr><th>Bundle</th><th>Exam / paper</th><th>City · shift</th><th>Status</th><th>Received</th></tr></thead>
          <tbody>{ov.bundles.map((b: any) => <tr key={b.bundleRef}><td className="mono small">{b.bundleRef}</td><td className="small">{b.examCode} · {b.paperRef} v{b.paperVersion} set {b.setLabel}</td>
            <td className="small">{b.city} · {b.shiftCode} {fmtDate(b.shiftStartsAt)}</td>
            <td><Badge value={b.status === 'KEY_HELD' ? 'RELEASED' : b.status === 'REJECTED' ? 'FAILED' : 'ENCRYPTED'} label={b.status === 'KEY_HELD' ? 'key held' : b.status.toLowerCase()} /><div className="small muted">{b.integrityDetail}</div></td>
            <td className="small">{fmtDate(b.receivedAt)}{b.keyReceivedAt && <div className="muted">key {fmtDate(b.keyReceivedAt)}</div>}</td></tr>)}</tbody></table></div>)}

      <h2>Submissions at the national server</h2>
      {subs.loading && !subs.data ? <Spinner /> : !subs.data?.length ? <Empty title="No submissions uploaded yet" /> : (
        <div className="card table-wrap"><table><thead><tr><th>Session</th><th>Exam · centre</th><th>Candidate</th><th>Answer events</th><th>Snapshot</th><th>SA4</th></tr></thead>
          <tbody>{subs.data.map((s: any) => <tr key={s.sessionRef}><td className="mono small">{s.sessionRef}</td><td className="small">{s.examCode} · {s.centreCode}</td><td className="mono small">{s.neid}</td>
            <td className="small">{s.eventsHeld} (final #{s.finalSeq})</td><td className="mono small">{s.sha256.slice(0, 12)}…<div className="muted">{fmtDate(s.receivedAt)}</div></td>
            <td><Badge value={s.sa4Status === 'DELIVERED' ? 'ACKNOWLEDGED' : 'PENDING'} label={s.sa4Status.toLowerCase()} />{s.sa4Receipt && <div className="small mono muted">{s.sa4Receipt}</div>}{s.sa4Error && <div className="small error-text">{s.sa4Error}</div>}</td></tr>)}</tbody></table></div>)}
    </>
  );
}
