// Browser E2E test of the NOEP UI (candidate journey, failure paths, manual review, admin screens).
// Prerequisites: app running on http://localhost:8080 with a FRESH database (delete backend/data, restart),
// Google Chrome installed. Run: cd e2e && npm install && npm test   (screenshots → e2e/shots/)
import { chromium } from 'playwright-core';
import fs from 'fs';

const BASE = process.env.NOEP_URL ?? 'http://localhost:8080';
const OUT = new URL('./shots/', import.meta.url).pathname;
fs.mkdirSync(OUT, { recursive: true });
const problems = [];
let stepName = 'start';
let n = 0;

const browser = await chromium.launch({ channel: 'chrome', headless: true });
const ctx = await browser.newContext({ viewport: { width: 1280, height: 900 } });

function watch(page, who) {
  page.on('console', (m) => { if (m.type() === 'error' && !/status of 4\d\d/.test(m.text())) problems.push(`[${who}/${stepName}] console: ${m.text()}`); });
  page.on('pageerror', (e) => problems.push(`[${who}/${stepName}] pageerror: ${e.message}`));
  page.on('response', (r) => { if (r.status() >= 500) problems.push(`[${who}/${stepName}] HTTP ${r.status()} ${r.url()}`); });
}
async function shot(page, name) { await page.screenshot({ path: `${OUT}${String(++n).padStart(2, '0')}-${name}.png`, fullPage: true }); }
async function step(page, name, fn) {
  stepName = name;
  try { await fn(); await shot(page, name); console.log('PASS', name); }
  catch (e) { problems.push(`[FAIL ${name}] ${e.message.split('\n')[0]}`); console.log('FAIL', name, e.message.split('\n')[0]); await shot(page, 'FAIL-' + name); throw e; }
}
const expectText = async (page, text, timeout = 8000) => page.getByText(text, { exact: false }).first().waitFor({ timeout });

async function register(page, identity, mobile, email, category = 'GEN', pwd = false) {
  await page.goto(`${BASE}/register`);
  await page.evaluate(() => sessionStorage.clear());
  await page.goto(`${BASE}/register`);
  await page.getByLabel('Mobile number').fill(mobile);
  await page.getByLabel('E-mail', { exact: true }).fill(email);
  await page.getByLabel('Aadhaar number').fill(identity);
  await page.getByRole('checkbox').check();
  await page.getByRole('button', { name: 'Send OTP' }).click();
  await expectText(page, 'Enter the OTP');
  await page.getByLabel('6-digit OTP').fill('123456');
  await page.getByRole('button', { name: 'Verify OTP' }).click();
  await expectText(page, 'Identity verified');
  await page.getByRole('button', { name: 'Continue with DigiLocker' }).click();
  await expectText(page, 'Consent request');
  await page.getByRole('button', { name: 'Allow' }).click();
  await expectText(page, 'Review your verified profile');
  await page.getByLabel('Category').selectOption(category);
  if (pwd) await page.getByLabel('person with benchmark disability').check();
  await page.getByLabel('Password', { exact: true }).fill('Strong@Pass123');
  await page.getByLabel('Confirm password').fill('Strong@Pass123');
  await page.getByLabel('profile details above are mine').check();
  await page.getByLabel('accept the platform terms').check();
  await page.getByRole('button', { name: /Create profile/ }).click();
  await expectText(page, 'Registration complete');
  return (await page.locator('.neid').innerText()).trim();
}

async function loginCandidate(page, id, pw = 'Strong@Pass123') {
  await page.goto(`${BASE}/login`);
  await page.getByLabel('NEID or e-mail').fill(id);
  await page.getByLabel('Password').fill(pw);
  await page.getByRole('button', { name: 'Log in' }).click();
  await page.waitForURL('**/dashboard');
}

async function logout(page) {
  await page.getByRole('button', { name: 'Logout' }).click();
  await page.waitForURL(/login/);
}

async function startApplication(page, examCode, qual) {
  await page.goto(`${BASE}/exams/${examCode}`);
  await page.getByLabel('Examination language').selectOption({ index: 1 });
  await page.getByLabel('highest qualification').selectOption(qual);
  await page.getByRole('button', { name: 'Start application' }).click();
  await page.waitForURL(/\/applications\/\d+$/);
  await expectText(page, 'Retrieve and review documents');
}

async function fetchDocs(page) {
  await page.getByRole('button', { name: /Fetch documents from DigiLocker/ }).click();
  await expectText(page, 'Consent request');
  await page.getByRole('button', { name: 'Allow' }).click();
  await expectText(page, 'Retrieved from DigiLocker');
}

const page = await ctx.newPage();
watch(page, 'candidate');
let neid;
try {
  await step(page, 'home', async () => { await page.goto(BASE); await expectText(page, 'One Nation, One Exam'); });
  await step(page, 'exams-public', async () => { await page.goto(`${BASE}/exams`); await expectText(page, 'Common University Entrance Test'); });

  await step(page, 'register-wrong-otp', async () => {
    await page.goto(`${BASE}/register`);
    await page.getByLabel('Mobile number').fill('9876500011');
    await page.getByLabel('E-mail', { exact: true }).fill('wrongotp@example.test');
    await page.getByLabel('Aadhaar number').fill('999900000003');
    await page.getByRole('checkbox').check();
    await page.getByRole('button', { name: 'Send OTP' }).click();
    await page.getByLabel('6-digit OTP').fill('000000');
    await page.getByRole('button', { name: 'Verify OTP' }).click();
    await expectText(page, 'OTP is incorrect');
    await page.getByRole('button', { name: 'Start again' }).click();
    await expectText(page, 'Your contact details');
  });

  await step(page, 'register-success', async () => { neid = await register(page, '999900000001', '9876500001', 'aarav.ui@example.test'); console.log('   NEID', neid); });
  await step(page, 'login-dashboard', async () => { await loginCandidate(page, neid); await expectText(page, 'Aarav Sharma'); });
  await step(page, 'apply-cuet', async () => startApplication(page, 'CUET-UG-27', 'CLASS_12'));
  await step(page, 'documents', async () => {
    await fetchDocs(page);
    await expectText(page, 'NOT APPLICABLE');
    if (await page.getByText('MISSING', { exact: true }).count()) throw new Error('optional documents shown as MISSING');
  });
  await step(page, 'eligibility', async () => {
    await page.getByRole('button', { name: 'Continue to eligibility' }).click();
    await page.getByRole('button', { name: 'Check eligibility' }).click();
    await expectText(page, 'You are eligible');
    await expectText(page, 'Class 12 marks 86.4% meet the required 50%');
    await page.getByRole('button', { name: 'Continue to city preferences' }).click();
  });
  await step(page, 'cities', async () => {
    await expectText(page, 'Examination city preferences');
    await page.getByRole('button', { name: '+ Delhi' }).click();
    await page.getByRole('button', { name: '+ Mumbai' }).click();
    await page.getByRole('button', { name: 'Move up' }).nth(1).click();
    await page.getByRole('button', { name: 'Save preferences' }).click();
    await expectText(page, 'City preferences saved');
  });
  await step(page, 'fee', async () => {
    await page.getByRole('button', { name: 'Calculate my fee' }).click();
    await expectText(page, '₹1,000.00');
    await page.getByRole('button', { name: 'Continue to payment' }).click();
    await expectText(page, 'Payment status');
  });
  await step(page, 'mockpay-fail', async () => {
    await page.getByRole('button', { name: /^Pay ₹/ }).click();
    await expectText(page, 'Secure Checkout');
    await page.getByRole('button', { name: 'Decline payment' }).click();
    await expectText(page, 'Payment failed', 15000);
  });
  await step(page, 'mockpay-success', async () => {
    await page.getByRole('button', { name: 'Retry payment' }).click();
    await expectText(page, 'Secure Checkout');
    await page.getByLabel('Payment confirmation').selectOption('DUPLICATE');
    await page.getByRole('button', { name: /^Pay ₹/ }).click();
    await expectText(page, 'Review and submit', 15000);
  });
  await step(page, 'submit', async () => {
    await page.getByRole('button', { name: 'Submit application' }).click();
    await expectText(page, 'Application submitted');
  });
  await step(page, 'confirmation', async () => {
    await page.getByRole('link', { name: /confirmation/ }).click();
    await expectText(page, 'Application confirmation');
  });
  for (const [p, t] of [['/dashboard', 'My applications'], ['/applications', 'My applications'], ['/documents', 'Class 12 marksheet'],
    ['/payments', 'Payment history'], ['/notifications', 'NEID'], ['/profile', 'Consent records']]) {
    await step(page, 'page' + p.replace('/', '-'), async () => { await page.goto(BASE + p); await expectText(page, t); });
  }
  await step(page, 'payment-receipt', async () => {
    await page.goto(`${BASE}/payments`);
    await page.getByRole('link', { name: 'Receipt' }).first().click();
    await expectText(page, 'Payment receipt');
  });
  await step(page, 'dev-inbox', async () => {
    await page.getByRole('button', { name: /Open SMS/i }).click();
    await expectText(page, 'messages sent by NOEP');
    await page.getByRole('button', { name: /Close SMS/ }).click();
  });
  await step(page, 'logout', async () => logout(page));

  // manual review + DigiLocker deny
  await step(page, 'register-meera', async () => register(page, '999900000004', '9876500004', 'meera.ui@example.test'));
  await step(page, 'meera-deny-digilocker', async () => {
    await loginCandidate(page, 'meera.ui@example.test');
    await startApplication(page, 'CUET-UG-27', 'CLASS_12');
    await page.getByRole('button', { name: /Fetch documents from DigiLocker/ }).click();
    await page.getByRole('button', { name: 'Deny' }).click();
    await expectText(page, 'You cancelled the DigiLocker request');
  });
  await step(page, 'meera-manual-review', async () => {
    await fetchDocs(page);
    await page.getByRole('button', { name: 'Continue to eligibility' }).click();
    await page.getByRole('button', { name: 'Check eligibility' }).click();
    await expectText(page, 'Awaiting review by an officer');
  });
  await step(page, 'logout2', async () => logout(page));

  // admin
  await step(page, 'admin-login', async () => {
    await page.goto(`${BASE}/admin/login`);
    await page.getByLabel('Username').fill('admin');
    await page.getByLabel('Password').fill('Admin@12345');
    await page.getByRole('button', { name: 'Log in' }).click();
    await expectText(page, 'Administration');
  });
  await step(page, 'admin-review', async () => {
    await page.goto(`${BASE}/admin/reviews`);
    await page.getByRole('link', { name: 'Open' }).first().click();
    await page.getByLabel('Review note').fill('Class XII marksheet verified offline with the board');
    await page.getByRole('button', { name: 'Approve as eligible' }).click();
    await expectText(page, 'APPROVED');
  });
  for (const [p, t] of [['/admin/exams', 'New examination'], ['/admin/applications', 'Applications'], ['/admin/payments', 'Payment transactions'],
    ['/admin/notifications', 'Notifications'], ['/admin/audit', 'Audit trail']]) {
    await step(page, 'admin' + p.replace(/\//g, '-'), async () => { await page.goto(BASE + p); await expectText(page, t); });
  }
  await step(page, 'admin-reconcile', async () => {
    await page.goto(`${BASE}/admin/payments`);
    await page.getByRole('button', { name: 'Run reconciliation' }).click();
    await expectText(page, 'Reconciliation:');
  });
  await step(page, 'admin-audit-verify', async () => {
    await page.goto(`${BASE}/admin/audit`);
    await page.getByRole('button', { name: 'Verify hash chain' }).click();
    await expectText(page, 'Hash chain intact');
  });
  await step(page, 'admin-exam-edit', async () => {
    await page.goto(`${BASE}/admin/exams`);
    await page.getByRole('link', { name: 'Edit' }).first().click();
    await expectText(page, 'Eligibility rules (versioned)');
    await page.getByRole('button', { name: 'Save changes' }).click();
    await expectText(page, 'Examination saved');
  });
  await step(page, 'admin-create-exam', async () => {
    await page.goto(`${BASE}/admin/exams/new`);
    await page.getByLabel('Code', { exact: true }).fill('MBA-CAT-27');
    await page.getByLabel('Series code').fill('MBA-CAT');
    await page.getByLabel('Name', { exact: true }).fill('Management Aptitude Test 2027 – UI test');
    await page.getByRole('button', { name: '+ Add city' }).click();
    await page.getByLabel('City 1', { exact: true }).fill('Pune');
    await page.getByLabel('State of city 1').fill('Maharashtra');
    await page.getByLabel('Graduation marksheet', { exact: true }).check();
    await page.getByRole('button', { name: '+ Custom' }).click();
    await page.getByLabel('Concession description').fill('');
    await page.getByRole('button', { name: 'Create examination' }).click();
    await expectText(page, 'Examination details');   // browser blocks the empty required field
    await page.getByLabel('Concession description').fill('SC candidates are exempt');
    await page.getByRole('button', { name: 'Create examination' }).click();
    await expectText(page, 'Eligibility rules (versioned)');
    await page.getByRole('button', { name: 'Save as new version' }).click();
    await expectText(page, 'New rule version stored');
    await page.goto(`${BASE}/admin/exams`);
    await page.getByRole('row', { name: /MBA-CAT-27/ }).getByRole('button', { name: 'Publish' }).click();
    await page.getByRole('row', { name: /MBA-CAT-27/ }).getByText('Published').waitFor();
  });
  await step(page, 'admin-rule-validation', async () => {
    await page.getByRole('row', { name: /MBA-CAT-27/ }).getByRole('link', { name: 'Edit' }).click();
    await page.getByLabel('Rule package (JSON)').fill('{"asOnDate":"2027-01-01","rules":[{"type":"AGE"}]}');
    await page.getByRole('button', { name: 'Save as new version' }).click();
    await expectText(page, 'AGE needs minAge or maxAge');
  });
  await step(page, 'mobile-view', async () => {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto(`${BASE}/admin`);
    await expectText(page, 'Administration');
  });
} catch (e) {
  /* recorded */
}
await browser.close();
console.log('\n==== PROBLEMS ====');
console.log(problems.length ? problems.join('\n') : 'none');
process.exit(problems.length ? 1 : 0);
