import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { api, ApiError } from '../api';
import { Badge, Empty, ErrorAlert, Spinner, fmtDate, useLoad } from '../components/ui';
import { allEvents, markAcked, newEventId, nextSeq, pendingEvents, saveEvent, type AnswerEvent } from '../cbt/localStore';

/* eslint-disable @typescript-eslint/no-explicit-any */

const STAGE_LABEL: Record<string, string> = {
  NOT_CHECKED_IN: 'Not checked in', NOT_STARTED: 'Checked in', READY: 'Ready to start', IN_PROGRESS: 'In progress',
  INTERRUPTED: 'Interrupted – resume', SUBMITTED: 'Submitted', MISSED: 'Missed',
};

/** Candidate: examinations with today's status. */
export function ExamHall() {
  const list = useLoad(() => api.get<any[]>('/api/candidates/me/cbt/exams'));
  return (
    <>
      <h1>Exam hall</h1>
      <p className="muted">Your computer-based examinations. On exam day, check in at the centre gate with your admit card; then open the examination on your allotted terminal.</p>
      {list.loading ? <Spinner /> : list.error ? <ErrorAlert error={list.error} /> : !list.data?.length ? <Empty title="No examinations allotted yet">Examinations appear here once a centre and seat are allotted.</Empty> : (
        <div className="app-list">{list.data.map((e: any) => (
          <div key={e.examCode + e.shiftCode} className={`card app-card ${e.stage === 'SUBMITTED' ? 'app-done' : ''}`}>
            <div className="app-card-top"><div><div className="small muted">{e.examCode} · shift {e.shiftCode}</div><h3>{e.examName}</h3></div>
              <Badge value={e.stage === 'NOT_STARTED' || e.stage === 'READY' ? 'ACTIVE' : e.stage} label={STAGE_LABEL[e.stage] ?? e.stage} /></div>
            <div className="small">{e.centreName ?? e.centreCity} · seat <span className="mono">{e.seat}</span> · {fmtDate(e.startsAt)} – {fmtDate(e.endsAt)}</div>
            <div className="app-card-foot"><span className="small muted">{e.message}</span>
              {e.sessionRef && e.stage !== 'MISSED' && <Link className="btn btn-sm" to={`/exam/${e.sessionRef}`}>{e.stage === 'SUBMITTED' ? 'View receipt' : 'Open examination'}</Link>}</div>
          </div>))}</div>)}
    </>
  );
}

// ------------------------------------------------------------------ clock: server time, advanced with a monotonic counter

function useServerClock() {
  const anchor = useRef<{ server: number; perf: number } | null>(null);
  const sync = useCallback((serverNow?: string) => { if (serverNow) anchor.current = { server: Date.parse(serverNow), perf: performance.now() }; }, []);
  const now = useCallback(() => (anchor.current ? anchor.current.server + (performance.now() - anchor.current.perf) : Date.now()), []);
  return useMemo(() => ({ sync, now }), [sync, now]);
}

/** Faint, tiled, diagonal NEID + seat watermark over the whole exam screen (deters photographing questions). */
function Watermark({ neid, seat }: { neid: string; seat: string }) {
  const url = useMemo(() => {
    const text = `${neid} · ${seat}`.replace(/[<>&"]/g, '');
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" width="440" height="260"><text x="220" y="130" text-anchor="middle" dominant-baseline="middle"
      transform="rotate(-28 220 130)" font-family="ui-monospace, Menlo, monospace" font-size="17" font-weight="600" fill="#0f172a">${text}</text></svg>`;
    return `url("data:image/svg+xml;utf8,${encodeURIComponent(svg)}")`;
  }, [neid, seat]);
  return <div className="exam-watermark" aria-hidden style={{ backgroundImage: url }} />;
}

function fmtLeft(ms: number) {
  const s = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60), sec = s % 60;
  return `${h > 0 ? `${h}:` : ''}${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}`;
}

type Saved = Record<string, { answer: any; marked: boolean; seq: number }>;

/** Candidate terminal for one examination session. */
export function ExamRoom() {
  const { ref = '' } = useParams();
  const clock = useServerClock();
  const [view, setView] = useState<any>(null);
  const [error, setError] = useState<unknown>(null);
  const [answers, setAnswers] = useState<Saved>({});
  const [current, setCurrent] = useState(0);
  const [visited, setVisited] = useState<Set<string>>(new Set());
  const [pending, setPending] = useState(0);
  const [saving, setSaving] = useState(false);
  const [edgeOk, setEdgeOk] = useState(true);
  const [cloudThrough, setCloudThrough] = useState(0);
  const [localSeq, setLocalSeq] = useState(0);
  const [receipt, setReceipt] = useState<any>(null);
  const [confirming, setConfirming] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);
  const [sendError, setSendError] = useState<string | null>(null);
  const [, tick] = useState(0);
  const edgeSeq = useRef(0);
  const flushing = useRef(false);
  const timers = useRef<Record<string, ReturnType<typeof setTimeout>>>({});
  const autoSubmitting = useRef(false);

  const questions = useMemo(() => {
    const out: any[] = [];
    (view?.paper?.sections ?? []).forEach((s: any) => s.questions.forEach((q: any) => out.push({ ...q, key: `${s.code}-${q.q}`, section: s })));
    return out;
  }, [view?.paper]);

  // ---------------------------------------------------------------- load / resume
  const load = useCallback(async (resume: boolean) => {
    try {
      let v = await api.get<any>(`/api/candidates/me/cbt/sessions/${ref}`);
      if (resume && v.status === 'IN_PROGRESS') v = await api.post<any>(`/api/candidates/me/cbt/sessions/${ref}/start`);
      clock.sync(v.serverNow);
      edgeSeq.current = v.lastSeq ?? 0;
      setCloudThrough(v.cloudSyncedThrough ?? 0);
      if (v.status === 'SUBMITTED') setReceipt(await api.get<any>(`/api/candidates/me/cbt/sessions/${ref}/receipt`));
      if (v.paper) {
        // merge the centre server's answers with anything this terminal saved but had not yet delivered
        const merged: Saved = {};
        (v.answers ?? []).forEach((a: any) => { merged[a.questionKey] = { answer: a.answer, marked: a.marked, seq: a.seq }; });
        const local = await allEvents(ref);
        local.forEach((e) => { if (!merged[e.questionKey] || merged[e.questionKey].seq < e.seq) merged[e.questionKey] = { answer: e.answer, marked: e.marked, seq: e.seq }; });
        setAnswers(merged);
        setLocalSeq(Math.max(edgeSeq.current, ...local.map((e) => e.seq), 0));
        setPending(local.filter((e) => !e.acked).length);
      }
      setView(v);
      setEdgeOk(true);
    } catch (e) {
      if (e instanceof ApiError && e.status === 0) setEdgeOk(false);
      setError(e);
    }
  }, [ref, clock]);

  useEffect(() => { load(true); }, [load]);

  // ---------------------------------------------------------------- send pending answers to the centre server
  const flush = useCallback(async () => {
    if (flushing.current) return;
    flushing.current = true;
    try {
      // drain: answers recorded while a request is in flight are picked up by the next round
      for (;;) {
        const all = await pendingEvents(ref);
        setPending(all.length);
        if (!all.length) break;
        const r = await api.post<any>(`/api/candidates/me/cbt/sessions/${ref}/events`, { events: all.slice(0, 200) });
        await markAcked(r.acked);
        edgeSeq.current = Math.max(edgeSeq.current, r.lastSeq);
        setCloudThrough(r.cloudSyncedThrough);
        clock.sync(r.serverNow);
        setEdgeOk(true);
        setSendError(null);
      }
    } catch (e) {
      if (e instanceof ApiError && e.status === 0) setEdgeOk(false);
      else if (e instanceof ApiError && ['SESSION_SUBMITTED', 'EXAM_TIME_OVER'].includes(e.code)) load(false);
      else setSendError(e instanceof Error ? e.message : 'The centre server did not accept the answers');
    } finally {
      flushing.current = false;
    }
  }, [ref, clock, load]);

  const inProgress = view?.status === 'IN_PROGRESS';
  useEffect(() => {
    if (!inProgress) return;
    const f = setInterval(() => { flush(); }, 3000);
    const hb = setInterval(async () => {
      try {
        const h = await api.post<any>(`/api/candidates/me/cbt/sessions/${ref}/heartbeat`);
        clock.sync(h.serverNow);
        setCloudThrough(h.cloudSyncedThrough);
        setEdgeOk(true);
        if (h.endsAt !== view?.endsAt) setView((v: any) => ({ ...v, endsAt: h.endsAt }));
        if (h.status === 'SUBMITTED') load(false);
      } catch (e) {
        if (e instanceof ApiError && e.status === 0) setEdgeOk(false);
      }
    }, 10000);
    const t = setInterval(() => tick((x) => x + 1), 500);
    return () => { clearInterval(f); clearInterval(hb); clearInterval(t); };
  }, [inProgress, flush, ref, clock, load, view?.endsAt]);

  // ---------------------------------------------------------------- record an answer change (durable first)
  const record = useCallback(async (key: string, answer: any, marked: boolean) => {
    setSaving(true);
    try {
      const seq = await nextSeq(ref, edgeSeq.current);
      const ev: AnswerEvent = { eventId: newEventId(), seq, questionKey: key, answer, marked, clientTime: new Date().toISOString() };
      await saveEvent(ref, ev);
      setLocalSeq((s) => Math.max(s, seq));
      setAnswers((a) => ({ ...a, [key]: { answer, marked, seq } }));
      setPending((p) => p + 1);
    } finally {
      setSaving(false);
    }
    flush();
  }, [ref, flush]);

  const change = (key: string, answer: any, debounce = false) => {
    const marked = answers[key]?.marked ?? false;
    setAnswers((a) => ({ ...a, [key]: { answer, marked, seq: a[key]?.seq ?? 0 } }));
    clearTimeout(timers.current[key]);
    if (debounce) timers.current[key] = setTimeout(() => { delete timers.current[key]; record(key, answer, marked); }, 700);
    else record(key, answer, marked);
  };
  const flushTyping = () => Object.keys(timers.current).forEach((k) => {
    clearTimeout(timers.current[k]);
    delete timers.current[k];
    record(k, answers[k]?.answer ?? null, answers[k]?.marked ?? false);
  });

  // ---------------------------------------------------------------- exam mode: no site chrome, full screen
  const [isFull, setIsFull] = useState(!!document.fullscreenElement);
  useEffect(() => {
    if (!inProgress) return;
    document.body.classList.add('exam-mode');
    const onFs = () => setIsFull(!!document.fullscreenElement);
    document.addEventListener('fullscreenchange', onFs);
    onFs();
    return () => { document.body.classList.remove('exam-mode'); document.removeEventListener('fullscreenchange', onFs); };
  }, [inProgress]);
  const enterFull = () => document.documentElement.requestFullscreen?.().catch(() => {});

  // ---------------------------------------------------------------- proctoring (warnings only)
  useEffect(() => {
    if (!inProgress || !view?.proctoring) return;
    const send = (type: string, description: string) => api.post(`/api/candidates/me/cbt/sessions/${ref}/activity`, { type, description }).catch(() => {});
    const vis = () => { if (document.visibilityState === 'hidden') send('TAB_HIDDEN', 'The examination tab was hidden'); };
    const fs = () => { if (!document.fullscreenElement) send('FULLSCREEN_EXIT', 'Left full-screen mode'); };
    document.addEventListener('visibilitychange', vis);
    document.addEventListener('fullscreenchange', fs);
    return () => { document.removeEventListener('visibilitychange', vis); document.removeEventListener('fullscreenchange', fs); };
  }, [inProgress, view?.proctoring, ref]);

  // ---------------------------------------------------------------- submission
  const remaining = view ? Date.parse(view.endsAt) - clock.now() : 0;
  const doSubmit = useCallback(async (auto: boolean) => {
    setSubmitError(null);
    flushTyping();
    await new Promise((r) => setTimeout(r, 50));
    await flush();
    const left = await pendingEvents(ref);
    if (left.length) {
      setSubmitError(`${left.length} answer(s) are saved on this terminal but have not reached the centre server yet. Stay on this page; submission continues automatically when the connection returns.`);
      return false;
    }
    try {
      const all = await allEvents(ref);
      const last = Math.max(edgeSeq.current, ...all.map((e) => e.seq), 0);
      const r = auto ? await api.post<any>(`/api/candidates/me/cbt/sessions/${ref}/time-up`)
        : await api.post<any>(`/api/candidates/me/cbt/sessions/${ref}/submit`, { lastSeq: last });
      setReceipt(r);
      setConfirming(false);
      if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
      await load(false);
      return true;
    } catch (e) {
      if (e instanceof ApiError && e.status === 0) { setEdgeOk(false); setSubmitError('The centre server cannot be reached. Your answers are safe on this terminal; submission will be retried.'); }
      else if (e instanceof ApiError && e.code === 'PENDING_ANSWERS') { await flush(); setSubmitError('Some answers were still being sent – please confirm again.'); }
      else if (e instanceof ApiError && e.code === 'TIME_REMAINING') { /* clock skew: try again shortly */ }
      else setSubmitError(e instanceof Error ? e.message : 'Submission failed');
      return false;
    }
  }, [ref, flush, load]); // eslint-disable-line react-hooks/exhaustive-deps

  useEffect(() => {
    if (!inProgress || remaining > 0 || autoSubmitting.current) return;
    autoSubmitting.current = true;
    const attempt = async () => { if (!(await doSubmit(true))) setTimeout(attempt, 3000); };
    attempt();
  }, [inProgress, remaining, doSubmit]);

  // ---------------------------------------------------------------- render
  if (error && !view) return <><Link to="/exam" className="small">← Exam hall</Link><ErrorAlert error={error} onRetry={() => { setError(null); load(true); }} /></>;
  if (!view) return <Spinner label="Opening your examination…" />;
  if (view.status === 'SUBMITTED') return <Submitted view={view} receipt={receipt} onRefresh={() => load(false)} />;
  if (!inProgress) return <Waiting view={view} clockNow={clock.now} onStart={async () => {
    try {
      document.documentElement.requestFullscreen?.().catch(() => {});
      const v = await api.post<any>(`/api/candidates/me/cbt/sessions/${ref}/start`);
      clock.sync(v.serverNow);
      setView(v);
      await load(false);
    } catch (e) { setError(e); }
  }} onRefresh={() => load(false)} error={error} />;

  const q = questions[current];
  const a = q ? answers[q.key] : undefined;
  const isAnswered = (k: string) => { const v = answers[k]?.answer; return v !== undefined && v !== null && v !== '' && !(Array.isArray(v) && !v.length) && !(typeof v === 'object' && !Array.isArray(v) && !Object.keys(v).length); };
  const counts = { answered: questions.filter((x) => isAnswered(x.key)).length, marked: questions.filter((x) => answers[x.key]?.marked).length };
  const go = (i: number) => { flushTyping(); setCurrent(i); setVisited((v) => new Set(v).add(questions[i].key)); };
  const saveStatus = saving ? ['Saving…', 'amber'] : pending > 0 ? [edgeOk ? 'Saved locally – sending to centre server' : `Saved locally (${pending} waiting – centre server unreachable)`, 'amber']
    : cloudThrough < localSeq ? ['Synced with centre server', 'blue'] : ['Synced with cloud', 'green'];

  return (
    <div className="exam-room">
      <Watermark neid={view.neid} seat={view.seat} />
      <div className="exam-bar">
        <div><b>{view.examName}</b><div className="small muted">{view.candidateName} · {view.neid} · seat <span className="mono">{view.seat}</span></div></div>
        <div className={`save-chip tone-${saveStatus[1]}`} role="status" aria-live="polite">{saveStatus[0]}</div>
        <div className={`exam-timer ${remaining < 5 * 60000 ? 'urgent' : ''}`} aria-label="Time remaining">{fmtLeft(remaining)}</div>
      </div>
      {sendError && edgeOk && <div className="alert alert-warning small">Answers are saved on this terminal but the centre server reported: {sendError}. Retrying automatically – inform the invigilator if this persists.</div>}
      {!isFull && document.fullscreenEnabled && <div className="fs-banner" role="alert">
        <span><b>You are not in full-screen mode.</b> The examination must be taken in full screen; leaving it is recorded for the invigilator.</span>
        <button className="btn btn-sm" onClick={enterFull}>Enter full screen</button></div>}
      {!edgeOk && <div className="alert alert-warning small">Connection to the centre server lost. Keep answering – every answer is saved on this terminal and will be sent automatically.</div>}
      <div className="cbt-body">
        <div className="card exam-question">
          {q && <>
            <div className="small muted">Section {q.section.code}: {q.section.title}{q.section.attempt ? ` · attempt any ${q.section.attempt} of ${q.section.questionCount}` : ''}</div>
            <div className="card-head"><h2>Question {current + 1} <span className="muted small">of {questions.length}</span></h2>
              <span className="small muted">{q.marks} mark{Number(q.marks) === 1 ? '' : 's'}{Number(q.negativeMarks) > 0 ? ` · −${q.negativeMarks} if wrong` : ''} · {q.type.replace(/_/g, ' ').toLowerCase()}</span></div>
            <QuestionInput q={q} value={a?.answer} onChange={(v, debounce) => change(q.key, v, debounce)} />
            <div className="row exam-actions">
              <button className="btn btn-secondary" disabled={current === 0} onClick={() => go(current - 1)}>← Previous</button>
              <button className="btn btn-secondary" onClick={() => change(q.key, null)}>Clear answer</button>
              <button className="btn btn-secondary" onClick={() => { flushTyping(); record(q.key, answers[q.key]?.answer ?? null, !a?.marked); }}>{a?.marked ? 'Unmark review' : 'Mark for review'}</button>
              <button className="btn" disabled={current === questions.length - 1} onClick={() => go(current + 1)}>Save &amp; next →</button>
            </div>
          </>}
        </div>
        <aside className="card exam-palette">
          <div className="small muted">{counts.answered} answered · {questions.length - counts.answered} not answered · {counts.marked} marked</div>
          {(view.paper.sections ?? []).map((s: any) => (
            <div key={s.code}><div className="palette-head">{s.code}. {s.title}</div>
              <div className="palette">{questions.map((x, i) => x.section.code !== s.code ? null : (
                <button key={x.key} aria-label={`Question ${i + 1}`} className={`pal ${isAnswered(x.key) ? 'ans' : visited.has(x.key) ? 'seen' : ''} ${answers[x.key]?.marked ? 'mark' : ''} ${i === current ? 'cur' : ''}`}
                  onClick={() => go(i)}>{i + 1}</button>))}</div></div>))}
          <div className="palette-key small"><span><span className="pal ans" />Answered</span><span><span className="pal seen" />Not answered</span><span><span className="pal" />Not visited</span><span><span className="pal mark" />Marked for review</span></div>
          <button className="btn btn-danger" style={{ width: '100%', marginTop: '1rem' }} onClick={() => { flushTyping(); setConfirming(true); }}>Submit examination</button>
        </aside>
      </div>
      {confirming && (
        <div className="modal-backdrop" role="dialog" aria-modal="true" aria-label="Submit examination">
          <div className="modal card">
            <h2>Submit examination?</h2>
            <table><tbody>
              <tr><td>Answered</td><td><b>{counts.answered}</b></td></tr>
              <tr><td>Not answered</td><td><b>{questions.length - counts.answered}</b></td></tr>
              <tr><td>Marked for review</td><td><b>{counts.marked}</b></td></tr>
              <tr><td>Time remaining</td><td><b>{fmtLeft(remaining)}</b></td></tr>
            </tbody></table>
            <p className="small">After submission you cannot change any answer.</p>
            {submitError && <div className="alert alert-warning small">{submitError}</div>}
            <div className="row"><button className="btn btn-secondary" onClick={() => setConfirming(false)}>Back to questions</button>
              <button className="btn btn-danger" onClick={() => doSubmit(false)}>Confirm submission</button></div>
          </div>
        </div>)}
      {!confirming && submitError && <div className="alert alert-warning small">{submitError}</div>}
    </div>
  );
}

function Waiting({ view, clockNow, onStart, onRefresh, error }: { view: any; clockNow: () => number; onStart: () => void; onRefresh: () => void; error: unknown }) {
  const [, tick] = useState(0);
  const refresh = useRef(onRefresh);
  refresh.current = onRefresh;
  useEffect(() => { const t = setInterval(() => tick((x) => x + 1), 1000); const p = setInterval(() => refresh.current(), 5000); return () => { clearInterval(t); clearInterval(p); }; }, []);
  const toStart = Date.parse(view.startsAt) - clockNow();
  return (
    <div style={{ maxWidth: 760, margin: '0 auto' }}>
      <Link to="/exam" className="small">← Exam hall</Link>
      <h1>{view.examName}</h1>
      <div className="card">
        <dl className="kv">
          <dt>Candidate</dt><dd>{view.candidateName} · <span className="mono">{view.neid}</span></dd>
          <dt>Seat</dt><dd className="mono">{view.seat} ({view.centreCode})</dd>
          <dt>Shift</dt><dd>{view.shiftCode} · {fmtDate(view.startsAt)} – {fmtDate(view.endsAt)}</dd>
          <dt>Status</dt><dd><Badge value={view.displayStatus === 'READY' ? 'ACTIVE' : view.displayStatus} label={STAGE_LABEL[view.displayStatus] ?? view.displayStatus} /></dd>
        </dl>
        <h3>Instructions</h3>
        <ul className="small">
          <li>The timer is kept by the centre server. Changing this computer's clock has no effect.</li>
          <li>Every answer is saved immediately on this terminal and sent to the centre server. If the connection drops, keep answering.</li>
          <li>Use <b>Mark for review</b> to revisit a question. Submit when done; the examination is submitted automatically when time runs out.</li>
          <li>Stay in full-screen mode. Leaving the examination window is recorded for the invigilator.</li>
        </ul>
        {toStart > 0 ? <p className="lead-number">Starts in <b>{fmtLeft(toStart)}</b></p> : !view.paperAvailable ? <p className="small muted">{view.waitingFor}</p> : null}
        {view.waitingFor && toStart > 0 && <p className="small muted">{view.waitingFor}</p>}
        <ErrorAlert error={error} />
        <button className="btn" disabled={!view.canStart} onClick={onStart}>{view.canStart ? 'Start examination' : 'Waiting for the start time'}</button>
        {!view.canStart && view.paperAvailable && <p className="small muted">The start window closed at {fmtDate(view.startClosesAt)}.</p>}
      </div>
    </div>
  );
}

function Submitted({ view, receipt, onRefresh }: { view: any; receipt: any; onRefresh: () => void }) {
  const refresh = useRef(onRefresh);
  refresh.current = onRefresh;
  useEffect(() => { if (receipt?.cloudStatus === 'SYNCED') return; const t = setInterval(() => refresh.current(), 5000); return () => clearInterval(t); }, [receipt?.cloudStatus]);
  const synced = receipt?.cloudStatus === 'SYNCED';
  return (
    <div style={{ maxWidth: 680, margin: '2rem auto' }}>
      <div className={`card verify-result ${synced ? 'verify-ok' : ''}`}>
        <h1>Examination submitted</h1>
        <p>{view.examName}</p>
        {receipt && <dl className="kv small" style={{ textAlign: 'left' }}>
          <dt>Submitted</dt><dd>{fmtDate(receipt.submittedAt)} ({receipt.mode === 'AUTO' ? 'automatically when time ran out' : 'by you'})</dd>
          <dt>Answered</dt><dd>{receipt.answered} of {receipt.total}</dd>
          <dt>Answer record</dt><dd className="mono">#{receipt.finalSeq} · {String(receipt.snapshotHash).slice(0, 16)}…</dd>
          <dt>Saved at</dt><dd>{synced ? <b>Centre server and national server</b> : <>Centre server. <b>Upload to the national server is pending</b> and happens automatically.</>}</dd>
        </dl>}
        <Link className="btn" to="/exam">Back to exam hall</Link>
      </div>
    </div>
  );
}

function QuestionInput({ q, value, onChange }: { q: any; value: any; onChange: (v: any, debounce?: boolean) => void }) {
  const c = q.content ?? {};
  switch (q.type) {
    case 'SINGLE_CORRECT':
      return <><p className="q-stem">{c.stem}</p><div className="options">{(c.options ?? []).map((o: any) => (
        <label key={o.key} className={`option ${value === o.key ? 'on' : ''}`}><input type="radio" name={q.key} checked={value === o.key} onChange={() => onChange(o.key)} /><span className="opt-key">{o.key}</span><span className="opt-text">{o.text}</span></label>))}</div></>;
    case 'MULTIPLE_CORRECT': {
      const sel: string[] = Array.isArray(value) ? value : [];
      return <><p className="q-stem">{c.stem}</p><p className="small muted">Select all that apply.</p><div className="options">{(c.options ?? []).map((o: any) => (
        <label key={o.key} className={`option ${sel.includes(o.key) ? 'on' : ''}`}><input type="checkbox" checked={sel.includes(o.key)}
          onChange={() => onChange(sel.includes(o.key) ? sel.filter((x) => x !== o.key) : [...sel, o.key].sort())} /><span className="opt-key">{o.key}</span><span className="opt-text">{o.text}</span></label>))}</div></>;
    }
    case 'TRUE_FALSE':
      return <><p className="q-stem">{c.stem}</p><div className="options">{[true, false].map((b) => (
        <label key={String(b)} className={`option ${value === b ? 'on' : ''}`}><input type="radio" name={q.key} checked={value === b} onChange={() => onChange(b)} /><span className="opt-text">{b ? 'True' : 'False'}</span></label>))}</div></>;
    case 'ASSERTION_REASON':
      return <><p className="q-stem"><b>Assertion (A):</b> {c.assertion}</p><p className="q-stem"><b>Reason (R):</b> {c.reason}</p><div className="options">{(c.options ?? []).map((o: string) => {
        const k = o.charAt(0);
        return <label key={k} className={`option ${value === k ? 'on' : ''}`}><input type="radio" name={q.key} checked={value === k} onChange={() => onChange(k)} /><span className="opt-key">{k}</span><span className="opt-text">{o.slice(3)}</span></label>;
      })}</div></>;
    case 'FILL_BLANK':
      return <><p className="q-stem">{c.stem}</p><label className="field-label">Your answer<input value={value ?? ''} onChange={(e) => onChange(e.target.value, true)} aria-label="Answer for the blank" /></label></>;
    case 'NUMERICAL':
      return <><p className="q-stem">{c.stem}</p><label className="field-label">Numerical answer{c.unit ? ` (${c.unit})` : ''}
        <input inputMode="decimal" value={value ?? ''} aria-label="Numerical answer" onChange={(e) => { const v = e.target.value; if (/^-?\d*\.?\d*$/.test(v)) onChange(v, true); }} /></label></>;
    case 'MATCHING': {
      const m: Record<string, string> = value && typeof value === 'object' ? value : {};
      return <><p className="q-stem">{c.stem}</p><table><tbody>{(c.left ?? []).map((l: any) => (
        <tr key={l.key}><td><b>{l.key}.</b> {l.text}</td><td><select aria-label={`Match for ${l.key}`} value={m[l.key] ?? ''} onChange={(e) => {
          const next = { ...m }; if (e.target.value) next[l.key] = e.target.value; else delete next[l.key]; onChange(next);
        }}><option value="">Choose…</option>{(c.right ?? []).map((r: any) => <option key={r.key} value={r.key}>{r.key}. {r.text}</option>)}</select></td></tr>))}</tbody></table></>;
    }
    case 'SHORT_ANSWER':
    case 'LONG_ANSWER': {
      const words = String(value ?? '').trim() ? String(value).trim().split(/\s+/).length : 0;
      return <><p className="q-stem">{c.stem}</p><textarea rows={q.type === 'LONG_ANSWER' ? 12 : 6} value={value ?? ''} aria-label="Your answer" onChange={(e) => onChange(e.target.value, true)} />
        <div className={`small ${c.wordLimit && words > c.wordLimit ? 'error-text' : 'muted'}`}>{words}{c.wordLimit ? ` / ${c.wordLimit}` : ''} words</div></>;
    }
    default:
      return <p className="muted">Unsupported question type {q.type}.</p>;
  }
}
