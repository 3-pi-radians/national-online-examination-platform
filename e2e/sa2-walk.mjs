import { chromium } from 'playwright-core';
const B = 'http://localhost:8090';
const b = await chromium.launch({ channel: 'chrome' });
const errors = [];
const page = await b.newPage({ viewport: { width: 1440, height: 950 } });
page.setDefaultTimeout(10000);
page.on('console', (m) => m.type() === 'error' && errors.push(m.text()));
page.on('pageerror', (e) => errors.push('PAGEERROR ' + e.message));
const shot = (n) => page.screenshot({ path: `shots/sa2run3/${n}.png`, fullPage: true });
const step = async (name, fn) => { try { await fn(); await shot(name); console.log('PASS', name); } catch (e) { await shot(name + '-FAIL'); console.log('FAIL', name, e.message.split('\n')[0]); } };
const staffLogin = async (key) => {
  await page.goto(B + '/staff/login');
  await page.getByLabel('E-mail', { exact: true }).fill(key.includes('@') ? key : key + '@noep.test'); await page.getByLabel('Password', { exact: true }).fill('Staff@12345');
  await page.getByRole('button', { name: /log in/i }).click(); await page.waitForURL('**/staff'); await page.waitForTimeout(500);
};
const logout = async () => { await page.getByRole('button', { name: 'Logout' }).click(); await page.waitForTimeout(300); };

await step('01-apply', async () => {
  await page.goto(B + '/staff/apply'); await page.getByLabel('Full name').fill('Dr. Test Applicant');
  await page.getByLabel('E-mail (login)').fill('walk.applicant@test.noep'); await page.getByLabel('Mobile number').fill('9876512345');
  await page.getByLabel(/^Password/).fill('Staff@12345'); await page.getByLabel('Educational qualifications').fill('Ph.D. Computer Science');
  await page.getByRole('button', { name: 'Computer Science and IT' }).click();
  await page.getByLabel('Upload document').setInputFiles({ name: 'degree.pdf', mimeType: 'application/pdf', buffer: Buffer.from('%PDF-1.4 walk') });
  await page.getByRole('checkbox').check(); await page.getByRole('button', { name: 'Submit application' }).click();
  await page.getByText('Application submitted').waitFor();
});
await step('02-admin-staff-list', async () => {
  await page.goto(B + '/admin/login'); await page.getByLabel('Username').fill('admin'); await page.getByLabel('Password', { exact: true }).fill('Admin@12345');
  await page.getByRole('button', { name: /log in/i }).click(); await page.waitForURL('**/admin');
  await page.goto(B + '/admin/staff'); await page.getByText('Dr. Test Applicant').waitFor();
});
await step('03-admin-approve', async () => {
  await page.getByText('Dr. Test Applicant').click(); await page.getByRole('button', { name: 'Start review' }).click(); await page.getByText('Review started').waitFor();
  await page.getByRole('button', { name: 'Question setter', exact: true }).click();
  await page.getByRole('button', { name: 'Computer Science and IT' }).click();
  await page.getByRole('button', { name: 'Approve with these roles' }).click(); await page.getByText('Approved', { exact: true }).first().waitFor();
});
await step('04-admin-vault-overview', async () => { await page.goto(B + '/admin/vault'); await page.getByText('Paper vault oversight').waitFor(); await logout(); });

await step('05-setter-dashboard', async () => { await staffLogin('setter.cs'); await page.getByText('Welcome').waitFor(); });
await step('06-question-bank', async () => { await page.goto(B + '/staff/questions'); await page.getByText('My questions').first().waitFor(); });
let qUrl = '';
await step('07-new-question', async () => {
  await page.goto(B + '/staff/questions/new'); await page.getByLabel('Topic', { exact: true }).fill('Graph Theory');
  await page.getByLabel('Question text (stem)').fill('How many edges does a tree with 10 vertices have?');
  for (const [k, t] of [['A', '9'], ['B', '10'], ['C', '11'], ['D', '20']]) await page.getByLabel(`Option ${k}`, { exact: true }).fill(t);
  await page.getByRole('button', { name: 'Save draft' }).click(); await page.waitForURL(/\/staff\/questions\/\d+/); qUrl = page.url();
  await page.getByRole('button', { name: 'Submit for moderation' }).click(); await page.getByText('Submitted for moderation').waitFor(); await logout();
});
await step('08-moderation-queue', async () => { await staffLogin('moderator'); await page.goto(B + '/staff/moderation'); await page.getByText('Graph Theory').waitFor(); });
await step('09-moderate-approve', async () => {
  await page.goto(qUrl); await page.getByRole('button', { name: 'Claim for moderation' }).click(); await page.getByText('Claimed for moderation').waitFor();
  await page.getByRole('button', { name: '✓ answer-key' }).click(); await page.getByRole('button', { name: 'Approve', exact: true }).click();
  await page.getByText('Recorded: APPROVE').waitFor(); await logout();
});
await step('10-translator', async () => { await staffLogin('translator'); await page.goto(B + '/staff/translations'); await page.getByRole('heading', { name: 'Translations' }).waitFor(); await logout(); });

await step('11-exam-admin-exams', async () => { await staffLogin('examadmin.gate'); await page.goto(B + '/staff/exams'); await page.getByRole('button', { name: 'Receive latest from SA1' }).click(); await page.getByText('GATE-27: ').waitFor(); });
await step('12-blueprints', async () => { await page.goto(B + '/staff/blueprints'); await page.getByText('GATE 2027').first().waitFor(); });
await step('13-papers', async () => { await page.goto(B + '/staff/papers'); await page.getByText('main paper').waitFor(); });
await step('14-paper-sealed-decrypt', async () => {
  await page.getByText('GATE 2027 – CS – main paper').click(); await page.getByText('Sealed: question content').first().waitFor();
  await page.getByRole('button', { name: 'Decrypt from vault' }).first().click(); await page.getByText('Question paper').first().waitFor();
});
await step('15-vault-keys', async () => { await page.goto(B + '/staff/vault'); await page.getByText('sa2-papers').first().waitFor(); });
await step('16-ceremonies-admin', async () => { await page.goto(B + '/staff/ceremonies'); await page.getByText('Key ceremonies').first().waitFor(); });
await step('17-generate-paper', async () => {
  await page.goto(B + '/staff/papers'); await page.getByRole('button', { name: 'Generate from blueprint' }).click();
  await page.getByRole('button', { name: 'Create', exact: true }).click(); await page.waitForURL(/\/staff\/papers\/\d+/); await page.getByText('Set A').first().waitFor();
  await page.getByRole('button', { name: 'Preview paper' }).first().click(); await page.getByText('Question paper').first().waitFor(); await logout();
});
await step('18-reviewer', async () => {
  await staffLogin('reviewer'); await page.goto(B + '/staff/papers'); await page.getByText('reserve paper').click();
  await page.getByRole('button', { name: 'Start review' }).click(); await page.getByText('Review started').waitFor();
  await page.getByRole('button', { name: 'Approve paper' }).click(); await page.getByText('Approved', { exact: true }).first().waitFor(); await logout();
});
await step('19-custodian', async () => {
  await staffLogin('custodian2'); await page.goto(B + '/staff/ceremonies');
  await page.getByRole('button', { name: 'Approve release' }).first().click(); await page.getByText('Approval recorded').waitFor(); await logout();
});
await step('20-applicant-pending', async () => { await staffLogin('applicant.chem'); await page.getByText('Your application is').waitFor(); await logout(); });
console.log('ERRORS', JSON.stringify(errors));
await b.close();
