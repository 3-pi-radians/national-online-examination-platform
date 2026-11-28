import { chromium } from 'playwright-core';
const B = 'http://localhost:8090';
const QR = process.env.QR_URL;
const b = await chromium.launch({ channel: 'chrome' });
const errors = [];
const page = await b.newPage({ viewport: { width: 1440, height: 950 } });
page.setDefaultTimeout(10000);
page.on('console', (m) => m.type() === 'error' && errors.push(m.text()));
page.on('pageerror', (e) => errors.push('PAGEERROR ' + e.message));
const shot = (n) => page.screenshot({ path: `shots/m3/${n}.png`, fullPage: true });
const step = async (name, fn) => { try { await fn(); await shot(name); console.log('PASS', name); } catch (e) { await shot(name + '-FAIL'); console.log('FAIL', name, e.message.split('\n')[0]); } };
const row = (text) => page.locator('tr', { hasText: text });

await step('01-verify-valid', async () => { await page.goto(QR); await page.getByText('Valid admit card').waitFor(); });
await step('02-centres', async () => {
  await page.goto(B + '/admin/login'); await page.getByLabel('Username').fill('admin'); await page.getByLabel('Password', { exact: true }).fill('Admin@12345');
  await page.getByRole('button', { name: /log in/i }).click(); await page.waitForURL('**/admin');
  await page.getByRole('link', { name: 'Centres' }).click(); await page.getByText('Salt Lake Sector V Test Centre').waitFor();
});
await step('03-approve-kolkata', async () => {
  await page.getByText('Salt Lake Sector V Test Centre').click(); await page.getByRole('button', { name: 'Approve' }).click();
  await page.getByText('Centre approved and active').waitFor();
});
await step('04-allocation-overview', async () => {
  await page.getByRole('link', { name: 'Allocation' }).click(); await page.getByText('Submitted applications').waitFor(); await page.getByText('Aarav Sharma').waitFor();
});
await step('05-reassign', async () => {
  await row('Aarav Sharma').getByRole('button', { name: 'Reassign' }).click();
  const dlg = page.getByRole('dialog'); await dlg.getByLabel('Centre').selectOption({ label: 'Delhi – Okhla Digital Examination Hub (DEL-002)' });
  await dlg.getByLabel('Reason').fill('Candidate requested a nearer centre'); await dlg.getByRole('button', { name: 'Reassign centre' }).click();
  await page.getByText('a new admit card was issued').waitFor(); await row('Aarav Sharma').getByText('DEL-002').waitFor();
});
await step('06-verify-replaced', async () => { await page.goto(QR); await page.getByText('This admit card was replaced by a newer one').waitFor(); await page.goBack(); });
await step('07-cancel', async () => {
  await page.goto(B + '/admin/allocation'); await page.getByText('Neel Baruah').waitFor();
  await row('Neel Baruah').getByRole('button', { name: 'Cancel' }).click();
  const dlg = page.getByRole('dialog'); await dlg.getByLabel('Reason').fill('Kolkata centre now open'); await dlg.getByRole('button', { name: 'Cancel allocation' }).click();
  await page.getByText('moved to the pending queue').waitFor();
});
await step('08-pending-assign', async () => {
  await page.getByRole('button', { name: /^Pending/ }).click(); await row('Neel Baruah').getByRole('button', { name: 'Assign centre' }).click();
  const dlg = page.getByRole('dialog'); await dlg.getByLabel('Centre').selectOption({ label: 'Kolkata – Salt Lake Sector V Test Centre (KOL-001)' });
  await dlg.getByLabel('Reason').fill('Second preference now available'); await dlg.getByRole('button', { name: 'Assign centre' }).click();
  await page.getByText('a new admit card was issued').waitFor();
});
await step('09-utilisation', async () => { await page.getByRole('button', { name: 'Centre utilisation' }).click(); await page.getByText('Salt Lake Sector V Test Centre').waitFor(); });
await step('10-preview-empty', async () => {
  await page.getByRole('button', { name: 'Generate preview' }).click(); await page.getByText('already has a centre').waitFor();
  await page.getByRole('button', { name: 'Discard' }).click();
});
await step('11-new-centre', async () => {
  await page.goto(B + '/admin/centres/new'); await page.getByLabel('Centre code').fill('PAT-001'); await page.getByLabel('Name').fill('Patliputra Digital Test Centre');
  await page.getByLabel('Address').fill('Kankarbagh Main Road'); await page.getByLabel('City').fill('Patna'); await page.getByLabel('State').fill('Bihar');
  await page.getByLabel('PIN code').fill('800020'); await page.getByRole('button', { name: '+ Add lab' }).click();
  await page.getByRole('button', { name: 'Register centre', exact: true }).click(); await page.getByText('now awaits approval').waitFor();
});
await step('12-candidate-dashboard', async () => {
  await page.getByRole('button', { name: 'Logout' }).click();
  await page.route('**/api/candidates/me/allocations', (r) => r.fulfill({ json: [
    { applicationId: 1, applicationNumber: 'NOEP-2026-GATE27-1', examCode: 'GATE-27', examName: 'Graduate Aptitude Test in Engineering (GATE) 2027', status: 'ALLOCATED', message: '',
      card: { cardNo: 'ADM-EXAMPLE01', status: 'VALID', centreName: 'Okhla Digital Examination Hub', address: 'Okhla Industrial Area Phase II, Delhi, Delhi 110020', city: 'Delhi', labCode: 'LAB-A', seat: 'LAB-A-001', shiftCode: 'S1', startsAt: '2027-02-06T04:00:00Z', reportingAt: '2027-02-06T03:00:00Z', issuedAt: '2026-11-28T01:00:00Z' } },
    { applicationId: 2, applicationNumber: 'NOEP-2026-JEEMAIN27-2', examCode: 'JEE-MAIN-27', examName: 'JEE Main 2027', status: 'PENDING', message: 'Your centre is being arranged; you will be notified', card: null }] }));
  await page.goto(B + '/login'); await page.getByLabel(/NEID|E-mail|Login/i).first().fill('ananya.iyer@noep.test'); await page.getByLabel('Password', { exact: true }).fill('Demo@12345');
  await page.getByRole('button', { name: /log in/i }).click(); await page.waitForURL('**/dashboard'); await page.getByText('Download admit card (PDF)').waitFor();
});
await step('13-mobile-allocation', async () => {
  await page.setViewportSize({ width: 390, height: 844 }); await page.goto(QR); await page.getByText('replaced').waitFor();
});
console.log('console errors:', errors.filter((e) => !e.includes('401')).slice(0, 5));
await b.close();
