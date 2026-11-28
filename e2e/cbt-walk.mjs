// Critical SA3 scenario in real Chrome: check-in → start → answer → internet outage → terminal offline and
// restarted → session recovered → submit (cloud pending) → internet restored → synced → SA4 receives snapshot.
import { chromium } from 'playwright-core';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';

const B = process.env.NOEP_URL ?? 'http://localhost:8090';
const results = [];
const errors = [];
const shot = (p, n) => p.screenshot({ path: `shots/sa3/${n}.png`, fullPage: true });
const step = async (p, name, fn) => {
  try { await fn(); await shot(p, name); console.log('PASS', name); results.push(true); }
  catch (e) { await shot(p, name + '-FAIL').catch(() => {}); console.log('FAIL', name, e.message.split('\n')[0]); results.push(false); }
};
const watch = (p) => { p.on('pageerror', (e) => errors.push('PAGEERROR ' + e.message)); p.on('console', (m) => m.type() === 'error' && !/Failed to load resource|ERR_INTERNET_DISCONNECTED|net::/.test(m.text()) && errors.push(m.text())); };

const browser = await chromium.launch({ channel: 'chrome' });
const staffCtx = await browser.newContext({ viewport: { width: 1440, height: 950 } });
const admin = await staffCtx.newPage(); watch(admin); admin.setDefaultTimeout(15000);
const invCtx = await browser.newContext({ viewport: { width: 1440, height: 950 } });
const inv = await invCtx.newPage(); watch(inv); inv.setDefaultTimeout(15000);
const userDir = mkdtempSync(join(tmpdir(), 'noep-terminal-'));
let term = await chromium.launchPersistentContext(userDir, { channel: 'chrome', viewport: { width: 1440, height: 950 } });
let cand = term.pages()[0] ?? await term.newPage(); watch(cand); cand.setDefaultTimeout(15000);

const adminLogin = async (p, u, pw) => {
  await p.goto(B + '/admin/login'); await p.getByLabel('Username').fill(u); await p.getByLabel('Password', { exact: true }).fill(pw);
  await p.getByRole('button', { name: /log in/i }).click(); await p.waitForURL('**/admin');
};
const candLogin = async () => {
  await cand.goto(B + '/login'); await cand.getByLabel(/NEID|E-mail|Login/i).first().fill('ananya.iyer@noep.test');
  await cand.getByLabel('Password', { exact: true }).fill('Demo@12345'); await cand.getByRole('button', { name: /log in/i }).click(); await cand.waitForURL('**/dashboard');
};
let drill = '';
let startsAt = 0;
const status = () => cand.locator('.save-chip').innerText();
async function answerCurrent(i) {
  const q = cand.locator('.exam-question');
  if (await q.locator('input[type=radio]').count()) await q.locator('label.option').nth(i % 2).click();
  else if (await q.locator('input[type=checkbox]').count()) { await q.locator('label.option').nth(0).click(); await q.locator('label.option').nth(2).click(); }
  else if (await q.getByLabel('Numerical answer').count()) await q.getByLabel('Numerical answer').fill('15');
  else if (await q.getByLabel('Answer for the blank').count()) await q.getByLabel('Answer for the blank').fill('7');
  else if (await q.locator('select').count()) { const n = await q.locator('select').count(); for (let k = 0; k < n; k++) await q.locator('select').nth(k).selectOption({ index: k + 1 }); }
  else if (await q.locator('textarea').count()) await q.locator('textarea').fill('A process has its own address space; threads share the address space of their process.');
  await cand.waitForTimeout(900);
}
const next = () => cand.getByRole('button', { name: /Save & next/ }).click();

await step(admin, '01-admin-start-drill', async () => {
  await adminLogin(admin, 'admin', 'Admin@12345');
  await admin.getByRole('link', { name: 'Exam delivery' }).click();
  await admin.getByRole('button', { name: 'Start a practice drill' }).click();
  await admin.getByText('Practice drill created').waitFor({ timeout: 60000 });
  drill = (await admin.locator('b.mono').first().innerText()).trim();
  const r = await admin.evaluate(async () => (await fetch('/api/admin/cbt/overview', { headers: { Authorization: 'Bearer ' + JSON.parse(sessionStorage.getItem('noep.session')).token } })).json());
  const ex = r.exams.find((e) => e.examCode.startsWith('DRILL')) ; startsAt = Date.parse(r.exams.filter((e) => e.examCode.startsWith('DRILL')).at(-1).shifts[0].startsAt);
  if (!drill.startsWith('DRILL') || !ex) throw new Error('no drill');
  console.log('   drill', drill, 'starts', new Date(startsAt).toISOString());
});
await step(inv, '02-invigilator-checkin', async () => {
  await adminLogin(inv, 'invigilator', 'Invig@12345');
  await inv.getByRole('link', { name: 'Centre ops' }).click();
  let found = false;
  for (const c of ['DEL-001', 'DEL-002']) {
    await inv.getByLabel('Centre', { exact: true }).selectOption(c); await inv.waitForTimeout(1500);
    await inv.getByLabel('Examination', { exact: true }).selectOption(drill).catch(() => {}); await inv.waitForTimeout(1500);
    const row = inv.locator('tr', { hasText: 'Ananya Iyer' });
    if (await row.count()) {
      const card = (await row.first().innerText()).match(/ADM-[A-Z0-9]+/)[0];
      await inv.getByPlaceholder('Scan QR or type ADM-…').fill(card); await inv.getByRole('button', { name: 'Verify' }).click();
      await inv.getByText(/Admit card valid|entry is still open/).waitFor();
      await inv.getByText('The candidate matches the admit card').click(); await inv.getByRole('button', { name: 'Record attendance' }).click();
      await inv.getByText(/Checked in Ananya Iyer/).waitFor(); found = true; break;
    }
  }
  if (!found) throw new Error('Ananya not in roster');
});
await step(cand, '03-candidate-waiting-room', async () => {
  await candLogin(); await cand.getByRole('link', { name: 'Exam hall' }).click();
  await cand.locator('.app-card', { hasText: drill }).getByRole('link', { name: 'Open examination' }).click();
  await cand.getByText('Instructions').waitFor();
});
await step(cand, '04-start-at-scheduled-time', async () => {
  const wait = startsAt - Date.now() + 2500;
  console.log('   waiting', Math.round(wait / 1000), 's for the shift to start');
  if (wait > 0) await cand.waitForTimeout(wait);
  await cand.getByRole('button', { name: 'Start examination' }).click({ timeout: 30000 });
  await cand.locator('.exam-timer').waitFor();
});
await step(cand, '05-answer-online', async () => {
  for (let i = 0; i < 3; i++) { await answerCurrent(i); await next(); }
  await cand.locator('.save-chip', { hasText: /Synced with (cloud|centre)/ }).waitFor({ timeout: 20000 });
});
await step(inv, '06-internet-outage', async () => {
  await inv.getByRole('button', { name: 'Simulate internet outage' }).click(); await inv.getByText('Internet link cut').waitFor();
});
await step(cand, '07-answer-during-outage', async () => {
  await answerCurrent(3); await next();
  await cand.locator('.save-chip', { hasText: /Synced with centre server/ }).waitFor({ timeout: 15000 });
});
await step(cand, '08-terminal-loses-network', async () => {
  await term.setOffline(true);
  await answerCurrent(4); await next(); await answerCurrent(5);
  await cand.locator('.save-chip', { hasText: /Saved locally/ }).waitFor({ timeout: 10000 });
});
await step({ screenshot: (o) => cand.screenshot(o) }, '09-terminal-restarted-and-recovered', async () => {
  await term.close();                                   // browser crash / terminal restart with unsent answers
  term = await chromium.launchPersistentContext(userDir, { channel: 'chrome', viewport: { width: 1440, height: 950 } });
  cand = term.pages()[0] ?? await term.newPage(); watch(cand); cand.setDefaultTimeout(15000);
  await candLogin(); await cand.getByRole('link', { name: 'Exam hall' }).click();
  await cand.locator('.app-card', { hasText: drill }).getByRole('link', { name: 'Open examination' }).click();
  await cand.locator('.exam-timer').waitFor();
  await cand.locator('.save-chip', { hasText: /Synced with centre server/ }).waitFor({ timeout: 20000 });
  const answered = await cand.locator('.exam-palette .small.muted').first().innerText();
  if (!/^6 answered/.test(answered)) throw new Error('expected 6 answered after recovery, got: ' + answered);
});
await step({ screenshot: (o) => cand.screenshot(o) }, '10-finish-and-submit', async () => {
  await cand.locator('.pal').nth(6).click(); await answerCurrent(6);
  await cand.getByRole('button', { name: 'Submit examination' }).click();
  await cand.getByRole('dialog').getByText('Answered', { exact: true }).waitFor();
  await cand.getByRole('button', { name: 'Confirm submission' }).click();
  await cand.getByText('Examination submitted').waitFor();
  await cand.getByText('Upload to the national server is pending').waitFor();
});
await step(inv, '11-internet-restored', async () => {
  await inv.getByRole('button', { name: 'Restore internet link' }).click(); await inv.getByText('Internet link restored').waitFor();
});
await step({ screenshot: (o) => cand.screenshot(o) }, '12-candidate-sees-national-confirmation', async () => {
  await cand.getByText('Centre server and national server').waitFor({ timeout: 20000 });
});
await step(admin, '13-sa4-received-snapshot', async () => {
  await admin.reload(); await admin.getByText('Submissions at the national server').waitFor();
  await admin.locator('tr', { hasText: drill }).getByText('delivered').first().waitFor({ timeout: 20000 });
});
await step(inv, '14-invigilator-dashboard', async () => { await inv.reload(); await inv.waitForTimeout(2500); });
console.log(`${results.filter(Boolean).length}/${results.length} passed`);
console.log('console errors:', errors.slice(0, 6));
await browser.close(); await term.close();
