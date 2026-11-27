# NOEP – Candidate Registration & Exam Application (M1)

National Online Examination Platform ("One Nation, One Exam") – working implementation of functional
module **M1 – Candidate Registration & Application**, owned by **SA1 Candidate Portal & Services**.
External systems (UIDAI Aadhaar OTP, DigiLocker, Razorpay-like payment gateway, SMS/e-mail) are
**simulated by mock providers behind the SA4 integration gateway contracts**. All internal business logic,
security controls, persistence, validation and auditing are real.

> Academic project – CSE752-2026-05. All identities and documents are synthetic. Do not enter real Aadhaar numbers.

## Quick start

Requirements: **Java 21**, **Maven 3.9+**, **Node 18+**. No database or Docker needed (embedded H2 by default).

```bash
# Option A – one deployable (UI + API on http://localhost:8080)
./scripts/build-all.sh                      # builds frontend, bundles it, runs all tests, packages jar
java -jar backend/target/noep-backend-1.0.0.jar

# Option B – development (hot reload)
cd backend  && mvn spring-boot:run          # API on :8080
cd frontend && npm install && npm run dev   # UI on http://localhost:5173 (proxies /api to :8080)
```

If Maven reports `JAVA_HOME is not defined correctly`, export it first, e.g.
`export JAVA_HOME=$(/usr/libexec/java_home -v 21)` (macOS) or point it at your JDK 21.

Useful URLs (backend): Swagger UI `http://localhost:8080/swagger-ui.html` · OpenAPI JSON `/v3/api-docs`
(a copy is in `docs/openapi.json`).

To start again with a clean database delete `backend/data/` and restart (demo data is reseeded).

## Demo accounts and test data

| What | Value |
|---|---|
| Mock Aadhaar OTP | **123456** (configurable: `NOEP_MOCK_UIDAI_OTP`) |
| Candidate (pre-registered, GEN) | `ananya.iyer@noep.test` / `Demo@12345` |
| Candidate (OBC, Bank PO attempts used up) | `vikram.rao@noep.test` / `Demo@12345` |
| Super admin | `admin` / `Admin@12345` |
| Exam configuration officer | `examadmin` / `Exam@12345` |
| Eligibility reviewer | `reviewer` / `Review@12345` |
| Finance officer (refunds) | `finance` / `Finance@12345` |

Synthetic identity numbers for **new registrations** (each can register once; the UI lists them in dev mode). Any other 12-digit number starting with `9999` (outside `99990000xxxx`) resolves to a stable, generated sample graduate, so you can register as many new candidates as you like:

| Identity number | Person | Demonstrates |
|---|---|---|
| 999900000001 | Aarav Sharma, Class 12 (2025, 86%) | Eligible for CUET-UG (fee ₹1000) |
| 999900000002 | Priya Verma, B.Com 72% | SSC CGL eligible with **zero fee** (women exempt); Bank PO ₹850 |
| 999900000003 | Rohan Das, born 1988 | **Not eligible** – over the age limit |
| 999900000004 | Meera Nair, Class 12 marksheet missing | **Manual review** for CUET-UG |
| 999900000005 | Arjun Meena, ST, 58% | Bank PO eligible via **category relaxation**, fee ₹175 (register with category ST) |
| 999900000006 | Sana Khan, PwD certificate unverifiable | **Manual review** (register with PwD ticked) |
| 999900000007 | Dev Patel, Class 12 45% | **Not eligible** – below minimum marks |
| 999900000008 | Kavya Reddy, OBC B.Tech | Eligible for Bank PO / SSC CGL (register with category OBC) |
| 999900000099 | – | UIDAI **provider error** |

Papers / subjects: GATE-27 offers 19 papers (CS, DA, EC, EE, ME, CE …; choose up to 2, fee charged per paper) and
JEE-MAIN-27 offers Paper 1 / 2A / 2B (up to 3). Candidates choose them in the *Papers & cities* step; they lock once the
fee is paid. Exam officers edit them under *Admin → Examinations → Papers / subjects*.

Seeded examinations: CUET-UG-27, JEE-MAIN-27, GATE-27, SSC-CGL-27, IBPS-PO-27 (open), STATE-TET-26 (closed),
NURSING-27 (unpublished draft) and four closed past Bank PO cycles used for attempt counting.

### SA2 – examination staff (password `Staff@12345`, login at `/staff/login`)

| E-mail | Role | Scope |
|---|---|---|
| `setter.cs@noep.test` | Question setter | CS, GA |
| `setter.phy@noep.test` | Question setter | PHY, MATH |
| `moderator@noep.test` | Moderator | CS, GA, MATH, PHY |
| `translator@noep.test` | Translator (English, Hindi, Tamil) | CS, GA |
| `reviewer@noep.test` | Paper reviewer | GATE, NTA |
| `examadmin.gate@noep.test` | Exam-body administrator | GATE, NTA |
| `examadmin.ssc@noep.test` | Exam-body administrator | SSC, IBPS |
| `custodian1/2/3@noep.test` | Key custodians | GATE, NTA |
| `applicant.chem@noep.test`, `applicant.mod@noep.test` | Pending applications (applied / under review) | – |
| `suspended@noep.test`, `rejected@noep.test` | Suspended / rejected staff | – |

The system administrator (`admin`) approves staff under *Admin → Staff*. Seeded papers: a GATE CS main paper
(encrypted, scheduled, 1 of 2 custodian approvals), a reserve paper awaiting review, a manual DA draft, and a
national mock test that is released automatically about 10 minutes after first start.

### Development-only mock controls

* **DigiLocker consent screen** (`/mock/digilocker/consent/...`): Allow / Deny, plus “DigiLocker error after
  consent” and “DigiLocker times out”.
* **MockPay checkout** (`/mock/pay/...`): choose UPI / card / net banking, then pay, fail, leave pending or cancel.
  Webhook delivery can be normal, **duplicated 3×**, delayed, or **never delivered** (use “Check payment status”).
* **Mock SMS / e-mail inbox**: floating button bottom-right; messages to `*@fail.test` or numbers ending `0000`
  fail and are retried (max 3 attempts).
* All of this exists only when `noep.mock.enabled=true`. With `SPRING_PROFILES_ACTIVE=prod` the application
  refuses to start if mocks, dev hints, seed data or the default pepper are enabled.

## End-to-end walkthrough (UI)

1. **Register** → enter mobile, e-mail, identity `999900000001`, consent → OTP `123456` → *Continue with DigiLocker*
   → *Allow* → review the verified profile → choose category, set password → **NEID issued**.
2. **Log in** with the NEID (no eKYC again) → *Examinations* → CUET-UG → choose language + highest qualification.
3. Wizard: **Documents** (DigiLocker consent) → **Eligibility** (rule-by-rule result) → **City preferences**
   (ordered, max 3) → **Fee** (server-calculated) → **Payment** (MockPay) → **Submit** → **Confirmation** with
   application number (different from the NEID). The dashboard shows the submitted application.
4. Admin: `reviewer` approves manual-review cases; `finance` refunds and reconciles; `examadmin` edits exams and
   publishes new eligibility rule versions; `admin` can verify the hash-chained audit trail.

The same journey is automated twice:

* API level: `./scripts/e2e-smoke.sh` (needs a running backend and `jq`).
* Browser level (real headless Chrome, 40 steps incl. failure paths, manual review and admin screens):
  start the app on a fresh database (delete `backend/data/`), then `cd e2e && npm install && npm test`.
  Screenshots of every step are written to `e2e/shots/`.

## Tests

```bash
cd backend && mvn test     # 67 tests: unit + full-stack API tests (H2, real security, mock providers)
```

| Test class | Covers |
|---|---|
| `RegistrationFlowTest` | success + NEID, duplicate person, wrong/expired OTP, retry limit, OTP rate limit, invalid/unknown identity, UIDAI error, DigiLocker cancel/error/timeout/forged state, weak password |
| `AuthSecurityTest` | NEID/e-mail login, lockout, session expiry, logout, unauthenticated access, candidate → admin APIs, RBAC per admin role, cross-candidate access, NEID uniqueness, audit-chain tamper detection |
| `EligibilityEngineTest` | all rules satisfied, qualification fail, age fail + relaxation, category thresholds, missing / unverifiable documents → manual review, attempt limits, invalid rule packages |
| `ApplicationFlowTest` | complete journey, closed window / unpublished exam, duplicate application, city-preference validation, ineligible cannot proceed, age + attempt failures, manual review approval, rule-version change, DigiLocker document failures, zero-fee waiver |
| `PaymentFlowTest` | idempotent orders, failed → retry → success, duplicate webhooks (single charge), receipt, refund, reconciliation, missing callback + status enquiry, pending, forged signature, tampered amount, cancel + retry, idempotency-key reuse |
| `PaperSelectionTest` | paper required / max / unknown / duplicate, fee per paper, fee reset on change, papers locked after payment |
| `StaffAccessTest`, `QuestionBankTest`, `PaperVaultTest`, `ReleaseAndExportTest`, `VaultCryptoTest` | SA2: onboarding, RBAC, maker-checker, question types, moderation, translations, blueprints, assembly, encryption and tampering, k-of-n release, SA3/SA4 contracts |
| `AdminExamConfigTest` | updating an exam unchanged / in place (documents, fee rules, cities), immutable code, duplicate fee codes |
| `NotificationTest` | templates, delivery failure, retries, give-up, manual retry, dev outbox |
| `ArchitectureTest` | SA1 uses only `sa4.gateway.api`; SA2 uses only the SA1 contract `sa1.examconfig.api`; SA2 strict layers |

