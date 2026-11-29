// Critical SA4 acceptance scenario, end to end over HTTP (real SA1 → SA2 → SA3 → SA4 pipeline):
// drill exam → check-in → candidates answer and submit (SA3) → snapshots reach SA4 → answer key exported from the vault →
// auto-evaluation → provisional key → challenge → expert + admin decision → final key + recalculation → descriptive
// evaluation + moderation → cutoffs → result generated, approved, published → scorecard → grievance → re-evaluation →
// revised result → audit trail.
import { randomUUID } from 'node:crypto';
const B = process.env.NOEP_URL ?? 'http://localhost:8090';
const results = [];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function call(method, path, token, body) {
  const res = await fetch(B + path, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) }, body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await res.text();
  let json; try { json = text ? JSON.parse(text) : null; } catch { json = text; }
  if (!res.ok) throw new Error(`${method} ${path} → ${res.status} ${typeof json === 'object' ? json?.code + ' ' + json?.message + (json?.details ? ' ' + JSON.stringify(json.details) : '') : String(json).slice(0, 60)}`);
  return { json, res };
}
const login = async (user, pw, admin = true) => (await call('POST', admin ? '/api/admin/auth/login' : '/api/auth/login', null, { loginId: user, password: pw })).json.token;
async function step(name, fn) {
  try { const r = await fn(); console.log('PASS', name, r ?? ''); results.push(true); }
  catch (e) { console.log('FAIL', name, e.message); results.push(false); throw e; }
}
function answerFor(q) {
  const c = q.content ?? {};
  switch (q.type) {
    case 'SINGLE_CORRECT': return c.options[0].key;
    case 'MULTIPLE_CORRECT': return [c.options[0].key];
    case 'TRUE_FALSE': return true;
    case 'NUMERICAL': return '15';
    case 'FILL_BLANK': return '7';
    case 'MATCHING': return { [c.left[0].key]: c.right[0].key };
    case 'ASSERTION_REASON': return 'A';
    default: return 'A process owns its memory; threads share the memory of their process.';
  }
}

const T = {};
let exam, startsAt, durationMin;
try {
  await step('01 logins', async () => {
    T.admin = await login('admin', 'Admin@12345'); T.ev = await login('evaladmin', 'Eval@12345'); T.inv = await login('invigilator', 'Invig@12345');
    T.e1 = await login('evaluator1', 'Eval@12345'); T.mod = await login('moderator1', 'Eval@12345'); T.exp = await login('expert1', 'Eval@12345');
    T.gr = await login('grievance1', 'Eval@12345'); T.ana = await login('ananya.iyer@noep.test', 'Demo@12345', false); T.vik = await login('vikram.rao@noep.test', 'Demo@12345', false);
  });
  await step('02 practice drill created (SA1 exam + allocation, SA2 paper + ceremony)', async () => {
    const d = (await call('POST', '/api/admin/cbt/dev/drill', T.admin, { startsInMinutes: 3, durationMinutes: 15 })).json;
    exam = d.examCode; startsAt = Date.parse(d.startsAt); durationMin = d.durationMinutes;
    return `${exam} starts ${d.startsAt}`;
  });
  await step('03 gate check-in of both candidates', async () => {
    for (const centre of ['DEL-001', 'DEL-002']) {
      const dash = (await call('GET', `/api/admin/cbt/centres/${centre}/dashboard?exam=${exam}`, T.inv)).json;
      for (const r of dash.candidates.filter((x) => !x.checkedIn)) {
        await call('POST', '/api/admin/cbt/checkin', T.inv, { admitCard: r.admitCardNo, centreCode: centre, identityMethod: 'BIOMETRIC_MOCK', identityConfirmed: true });
      }
    }
  });
  console.log('   waiting', Math.round((startsAt - Date.now()) / 1000) + 3, 's for the shift to start');
  await sleep(Math.max(0, startsAt - Date.now()) + 3000);
  await step('04 candidates answer every question and submit (SA3)', async () => {
    for (const tok of [T.ana, T.vik]) {
      const ses = (await call('GET', '/api/candidates/me/cbt/exams', tok)).json.find((e) => e.examCode === exam);
      const s = (await call('POST', `/api/candidates/me/cbt/sessions/${ses.sessionRef}/start`, tok)).json;
      const events = []; let seq = 0;
      for (const sec of s.paper.sections) for (const q of sec.questions) events.push({ eventId: randomUUID(), seq: ++seq, questionKey: `${sec.code}-${q.q}`, answer: answerFor(q), marked: false, clientTime: new Date().toISOString() });
      await call('POST', `/api/candidates/me/cbt/sessions/${ses.sessionRef}/events`, tok, { events });
      await call('POST', `/api/candidates/me/cbt/sessions/${ses.sessionRef}/submit`, tok, { lastSeq: seq });
    }
  });
  await step('05 answer snapshots synced to the national server and received by SA4', async () => {
    await call('POST', '/api/admin/cbt/sync', T.admin);
    const sheets = (await call('GET', `/api/admin/eval/exams/${exam}/sheets`, T.ev)).json;
    if (sheets.length !== 2) throw new Error('expected 2 sheets, got ' + sheets.length);
    return sheets.map((s) => s.status).join(', ');
  });
  const end = startsAt + durationMin * 60000;
  console.log('   waiting', Math.round((end - Date.now()) / 1000) + 5, 's for the examination to end (answer keys are exported only afterwards)');
  await sleep(Math.max(0, end - Date.now()) + 5000);
  let keyRef;
  await step('06 answer key exported from the vault; objective answers evaluated automatically', async () => {
    await call('POST', `/api/admin/eval/dev/export-key?exam=${exam}`, T.ev);
    keyRef = (await call('GET', `/api/admin/eval/keys?exam=${exam}`, T.ev)).json[0].keyRef;
    const sheets = (await call('GET', `/api/admin/eval/exams/${exam}/sheets`, T.ev)).json;
    if (!sheets.every((s) => s.status === 'AWAITING_EVALUATION')) throw new Error(JSON.stringify(sheets.map((s) => s.status)));
    return `objective marks ${sheets.map((s) => s.objective).join(', ')}`;
  });
  let chRef;
  await step('07 provisional key published; candidate challenges a question', async () => {
    await call('POST', `/api/admin/eval/keys/${keyRef}/provisional`, T.ev, { deadline: new Date(Date.now() + 40000).toISOString() });
    const k = (await call('GET', '/api/candidates/me/eval/keys', T.ana)).json.find((x) => x.examCode === exam);
    const q = k.questions.find((x) => x.question.evaluation !== 'MANUAL').question.questionKey;
    chRef = (await call('POST', '/api/candidates/me/eval/challenges', T.ana, { keyRef, questionKey: q, explanation: 'The question is ambiguous; two options can be defended from the standard text.' })).json.challengeRef;
    return `${chRef} on ${q}`;
  });
  await step('08 subject expert recommends dropping the question; administrator accepts', async () => {
    await call('POST', `/api/admin/eval/challenges/${chRef}/assign`, T.ev, { expert: 'expert1' });
    await call('POST', `/api/admin/eval/challenges/${chRef}/recommend`, T.exp, { accept: true, reason: 'Ambiguous wording', correctedKey: { bonus: true } });
    await call('POST', `/api/admin/eval/challenges/${chRef}/decide`, T.ev, { accept: true, reason: 'Question dropped; full marks to all' });
  });
  console.log('   waiting for the challenge window to close');
  await sleep(42000);
  await step('09 final key published; affected scores recalculated', async () => {
    const f = (await call('POST', `/api/admin/eval/keys/${keyRef}/final`, T.ev, { note: 'after challenges' })).json;
    const sheets = (await call('GET', `/api/admin/eval/exams/${exam}/sheets`, T.ev)).json;
    const d = (await call('GET', `/api/admin/eval/sheets/${sheets[0].sheetRef}`, T.ev)).json;
    if (!d.items.some((i) => i.outcome === 'BONUS')) throw new Error('bonus not applied');
    return `key v${f.versionNo} ${f.status}; recalculation entries ${d.history.filter((h) => h.kind === 'RECALCULATION').length}`;
  });
  await step('10 descriptive answers assigned, evaluated and moderated', async () => {
    await call('POST', `/api/admin/eval/exams/${exam}/auto-assign`, T.ev);
    for (const a of (await call('GET', '/api/admin/eval/my/assignments', T.e1)).json.filter((x) => x.examCode === exam && x.status === 'ASSIGNED')) {
      const o = (await call('GET', `/api/admin/eval/assignments/${a.id}`, T.e1)).json;
      await call('PUT', `/api/admin/eval/assignments/${a.id}`, T.e1, { marks: o.detail.map((i) => ({ itemId: i.itemId, marks: Number(i.maxMarks) * 0.6, comment: 'Covers the main point' })), submit: true });
    }
    for (const a of (await call('GET', '/api/admin/eval/moderation', T.mod)).json.filter((x) => x.examCode === exam)) await call('POST', `/api/admin/eval/assignments/${a.id}/moderate`, T.mod, { revisions: [] });
    const sheets = (await call('GET', `/api/admin/eval/exams/${exam}/sheets`, T.ev)).json;
    if (!sheets.every((s) => s.status === 'EVALUATED')) throw new Error(JSON.stringify(sheets.map((s) => s.status)));
    return `totals ${sheets.map((s) => `${s.raw}/${s.max}`).join(', ')}`;
  });
  let ver;
  await step('11 cutoffs configured; result generated, approved and published', async () => {
    await call('PUT', `/api/admin/eval/exams/${exam}/config`, T.ev, { normalisationMethod: 'NONE', tieBreak: ['OBJECTIVE_MARKS', 'FEWER_WRONG'], cutoffs: [{ category: 'GEN', minMarks: 1 }, { category: 'OBC', minMarks: 1 }] });
    ver = (await call('POST', `/api/admin/eval/exams/${exam}/results`, T.ev, { note: 'first result' })).json;
    await call('POST', `/api/admin/eval/results/${ver.id}/approve`, T.ev, {});
    await call('POST', `/api/admin/eval/results/${ver.id}/publish`, T.ev, {});
    return `v${ver.versionNo}: ${ver.summary.candidates} candidates, ${ver.summary.qualified} qualified`;
  });
  await step('12 candidate views the result and downloads the scorecard', async () => {
    const r = (await call('GET', '/api/candidates/me/eval/results', T.ana)).json.find((x) => x.examCode === exam);
    const res = await fetch(`${B}/api/candidates/me/eval/results/${exam}/scorecard.pdf`, { headers: { Authorization: 'Bearer ' + T.ana } });
    const head = Buffer.from(await res.arrayBuffer()).subarray(0, 4).toString();
    if (head !== '%PDF') throw new Error('scorecard is not a PDF');
    return `rank ${r.entry.overallRank}, ${r.entry.rawTotal}/${r.entry.maxTotal}`;
  });
  let gr;
  await step('13 candidate raises a grievance; official reviews; moderator re-evaluates; resolved', async () => {
    gr = (await call('POST', '/api/candidates/me/eval/grievances', T.vik, { examCode: exam, category: 'INCORRECT_EVALUATION', description: 'My descriptive answer covers every rubric point but was under-marked.' })).json.grievanceRef;
    await call('POST', `/api/admin/eval/grievances/${gr}/assign`, T.ev, { officer: 'grievance1' });
    const vik = (await call('GET', `/api/admin/eval/exams/${exam}/sheets`, T.ev)).json;
    const sheetsDetail = await Promise.all(vik.map(async (s) => (await call('GET', `/api/admin/eval/sheets/${s.sheetRef}`, T.ev)).json));
    const vikMe = (await call('GET', '/api/candidates/me/eval/results', T.vik)).json.find((x) => x.examCode === exam).entry.neid;
    const sh = sheetsDetail.find((d) => d.neid === vikMe);
    const manual = sh.items.find((i) => i.mode === 'MANUAL' && i.outcome === 'MARKED');
    await call('POST', `/api/admin/eval/sheets/${sh.sheetRef}/revise`, T.mod, { questionKey: manual.questionKey, marks: Number(manual.max), reason: 'Re-checked: all rubric points present', grievanceRef: gr });
    await call('POST', `/api/admin/eval/grievances/${gr}/act`, T.gr, { action: 'RESOLVE', text: `Re-evaluated: ${manual.questionKey} now ${manual.max}`, outcome: 'MARKS_REVISED' });
    return gr;
  });
  await step('14 revised result generated and published (v1 superseded)', async () => {
    const v2 = (await call('POST', `/api/admin/eval/exams/${exam}/results`, T.ev, { note: `Revised after grievance ${gr}` })).json;
    await call('POST', `/api/admin/eval/results/${v2.id}/approve`, T.ev, {});
    await call('POST', `/api/admin/eval/results/${v2.id}/publish`, T.ev, {});
    const vs = (await call('GET', `/api/admin/eval/exams/${exam}/results`, T.ev)).json.map((v) => `v${v.versionNo} ${v.status}`);
    const r = (await call('GET', '/api/candidates/me/eval/results', T.vik)).json.find((x) => x.examCode === exam);
    return `${vs.join(', ')}; Vikram now ${r.entry.rawTotal}`;
  });
  await step('15 audit trail holds every step', async () => {
    const a = (await call('GET', '/api/admin/audit-events?limit=1000', T.admin)).json;
    const items = Array.isArray(a) ? a : a.items ?? a.content ?? [];
    const actions = new Set(items.map((x) => x.action));
    const need = ['EV_SHEET_RECEIVED', 'EV_KEY_RECEIVED', 'EV_KEY_PROVISIONAL', 'EV_CHALLENGE_DECIDED', 'EV_KEY_FINAL', 'EV_FINALISED', 'EV_RESULT_GENERATED', 'EV_RESULT_PUBLISHED', 'EV_GRIEVANCE_RESOLVE', 'EV_MARKS_REVISED'];
    const missing = need.filter((x) => !actions.has(x));
    if (missing.length) throw new Error('missing audit actions ' + missing.join(', '));
    return `${need.length} action types present`;
  });
} catch { /* reported above */ }
console.log(`${results.filter(Boolean).length}/${results.length} passed${exam ? ' · exam ' + exam : ''}`);
