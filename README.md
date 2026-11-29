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
| Centre invigilator (DEL-001, DEL-002) | `invigilator` / `Invig@12345` |
| SA4 evaluation team (password `Eval@12345`) | `evaladmin`, `evaluator1` (all exams), `evaluator2` (GATE-27 only), `moderator1`, `expert1`, `grievance1`, `official1` |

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

### SA1 – M3: examination centres, allocation and admit cards

* **Centres** (*Admin → Centres*): register a centre with its labs and seats per lab. New centres wait for
  approval (`admin`); only **active** centres receive candidates. Seeded: 8 active centres (Delhi ×2, Mumbai,
  Pune, Bengaluru, Hyderabad, Kanpur, Chennai) and Kolkata awaiting approval. On a fresh database 12 synthetic
  GATE-27 candidates with submitted applications are also seeded.
* **Allocation** (*Admin → Allocation*, `admin` or `examadmin`): pick an exam → **Generate preview** (reserves
  nothing) → **Confirm** (writes allocations, issues admit cards, notifies candidates; repeating it is harmless).
  Rule: preferred cities in order → the centre in that city with most free seats → earliest shift with a free
  seat → first free seat. Optionally, if all preferred cities are full, the nearest city with space
  (straight-line distance from a built-in city table). Anyone left over goes to the **pending queue**, where an
  administrator assigns a centre by hand. **Reassign** and **Cancel** need a reason; the old admit card stops
  verifying. A preview is rejected as stale if centres, seats or applications changed after it was generated.
* **Admit cards**: PDF with a locally generated QR code. The QR holds only a signed random token; scanning it
  opens `/verify-admit-card`, which shows whether the card is valid, replaced or revoked. Candidates download
  their card from the dashboard. Set `NOEP_ADMIT_CARD_SECRET` in production (the app refuses to start in the
  `prod` profile with the default).
* **Reports**: allotted list, pending queue, centre utilisation and CSV export on the allocation page.

### SA3 – computer-based exam delivery

* **Try it now** (development mode): *Admin → Exam delivery → Start a practice drill*. A 20-minute exam for Ananya
  and Vikram starts in about 4 minutes. Its paper goes through the real paper vault: sealed, released by 2 of 3
  key custodians, and delivered encrypted to the Delhi centres.
* **Gate check-in** (`invigilator`, *Centre ops*): enter the admit card number or the scanned QR link. The card,
  centre and reporting window are checked, then identity is confirmed (simulated biometric or a photo-ID check).
  Attendance is recorded once, late arrivals are flagged, and entry closes after the configured late-entry time.
* **Candidate** (*Exam hall*): the paper opens only when the shift starts. The timer follows the centre server's
  clock, so changing the computer's clock does nothing.
  * Supported question types: single and multiple choice, true/false, fill-in, numerical, matching,
    assertion–reason and descriptive.
  * The screen also has a question palette, mark for review, and manual submission with a confirmation step.
    The exam submits itself automatically when time runs out.
* **Autosave, local-first:**
  * Each answer change gets an id and a sequence number. It is written encrypted to the browser (IndexedDB),
    then sent to the centre edge server, then uploaded to the national server.
  * The status chip shows *Saving*, *Saved locally*, *Synced with centre server* and *Synced with cloud*.
  * An older answer event never overwrites a newer one, and repeated events have no effect.
* **Offline behaviour** (development control: *Simulate internet outage* on *Centre ops*):
  * Candidates keep answering. Answers and submissions wait at the edge and upload when the link returns.
  * If the terminal itself is cut off or restarted, unsent answers stay in the browser and are re-sent when
    the session resumes.
  * A submission made offline is final at the centre and shown as *upload pending*, never as received
    nationally.
* **After submission:** an immutable answer snapshot with its SHA-256 goes to the national server, then to SA4.
  SA4 is a local stand-in for now; it verifies the hash and returns a receipt.
* **Invigilator dashboard:** attendance, seat, session state (including interrupted sessions), time left,
  upload status, incidents and assistance requests. Tab-switch and full-screen-exit events appear as warnings
  only: they never disqualify anyone, and no answers are shown.
* **Administrator** (*Exam delivery*): check-in window, late-entry time and proctoring per exam; edge-server
  status; encrypted papers held at each centre; national submissions with their SA4 status. Extra time can be
  granted per session through the API.
* **Production:** set `NOEP_CBT_EDGE_ROOT_SECRET`. The `prod` profile refuses to start with the development value.
* Browser scenario: `cd e2e && node cbt-walk.mjs` (app on port 8090). It covers check-in, start, answering, an
  internet outage, an offline terminal, a browser restart and recovery, submission, re-sync and SA4 receipt.
  Takes about 6 minutes.

### SA4 – evaluation, results and grievances

* **Answer sheets** reach SA4 from exam delivery (contract `sa4.answer-sheet-intake.v1`).
  * The SHA-256 is verified, each session is stored once, and incomplete or inconsistent snapshots are kept as
    *invalid*. A sheet waits until its answer key arrives.
* **Answer keys** come from the paper vault after the examination, together with the question papers (contract
  `sa4.answer-key-intake.v1`). Every revision becomes a new key version.
* **Automatic evaluation** covers single and multiple choice, true/false, numerical (with tolerance), fill-in,
  matching and assertion–reason.
  * Negative marking applies to wrong attempts, and "attempt any N" sections count only the first N attempted.
  * Every question gets an evaluation record.
* **Descriptive answers** are assigned to evaluators within their examinations (one by one, or with auto-assign).
  * Marking is blind (no candidate identity), with the model answer and rubric shown.
  * Moderation approves or changes marks, and every change needs a reason. Original and revised marks are both
    kept in the marks history.
* **Answer keys and challenges:**
  * A provisional key is published with a challenge deadline. Candidates challenge questions, with an optional
    PDF or image.
  * A subject expert recommends a decision (a corrected key, or dropping the question for everyone), and the
    evaluation administrator decides.
  * Publishing the final key creates a new version and re-marks every affected sheet.
* **Results:**
  * Normalisation is configurable per examination: none, percentile per shift, or z-score across shifts. Raw and
    normalised marks are stored separately.
  * Tie-break rules are configurable, and cutoffs are set per category with optional section cutoffs.
  * A readiness check lists what still blocks results. Results are then generated, approved and published as
    numbered versions; candidates see nothing before publication.
  * If marks change after publication, the result is marked stale and a revised version (with a note) supersedes
    it. Candidates download a PDF scorecard.
* **Grievances** move through submitted, under review, information required, then resolved or rejected.
  * Internal remarks stay hidden from the candidate.
  * "Marks revised" can only be recorded after a moderator has revised the sheet, quoting the grievance
    reference. That change leads to a revised result.
* **Team:** a system administrator creates evaluation accounts and sets roles and examination scopes. Changes go
  through SA1's directory contract and are audited.
* **Try it:** start a practice drill (at least 15 minutes) and let both candidates finish. After it ends, open
  *Evaluation → Answer keys & challenges → Fetch drill answer key from vault (dev)*, then work through the tabs.
* Acceptance scenario over HTTP: `cd e2e && node sa4-lifecycle.mjs` (app on port 8090, about 20 minutes). It runs
  the full lifecycle from check-in to the revised result and audit trail.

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
cd backend && mvn test     # 117 tests: unit + full-stack API tests (H2, real security, mock providers)
```

| Test class | Covers |
|---|---|
| `RegistrationFlowTest` | success + NEID, duplicate person, wrong/expired OTP, retry limit, OTP rate limit, invalid/unknown identity, UIDAI error, DigiLocker cancel/error/timeout/forged state, weak password |
| `AuthSecurityTest` | NEID/e-mail login, lockout, session expiry, logout, unauthenticated access, candidate → admin APIs, RBAC per admin role, cross-candidate access, NEID uniqueness, audit-chain tamper detection |
| `EligibilityEngineTest` | all rules satisfied, qualification fail, age fail + relaxation, category thresholds, missing / unverifiable documents → manual review, attempt limits, invalid rule packages |
| `AllocationEngineTest` | first/second/third preference, full cities, nearest-city fallback, no centre / shift / preferences, capacity never exceeded, no seat used twice, shift order, spreading across centres, submission-time priority, determinism, already-taken seats, 20 000-candidate batch |
| `AllocationApiTest` | centre lifecycle + permissions, preview reserves nothing, confirm + idempotent repeat, stale preview, concurrent confirmations, reassign / cancel / manual assign, admit-card QR verification (valid, replaced, revoked, tampered), candidate view + PDF, CSV export |
| `CbtDeliveryTest` | QR / card check-in, wrong centre, identity, duplicate and late check-in; bundle integrity, wrong release key, paper locked until start; autosave ids and sequences, duplicate and out-of-order events, recovery after restart, encryption at rest; outage → submit pending → resync → SA4; authoritative timer, extra time, auto-submit, SA4 retry; proctoring warnings, incidents, access rules |
| `EvaluationDomainTest` | every objective type, negative marking, dropped questions, "attempt any N", normalisation methods, tie-breaks and shared ranks |
| `EvaluationLifecycleTest` | sheet integrity, duplicates and invalid sheets, auto-evaluation, scoped assignment, blind marking, moderation with reasons and history, provisional/final keys, challenges and recalculation, cutoffs and merit lists, approval and publication rights, scorecards, revisions, grievances, team management and audit |
| `ApplicationFlowTest` | complete journey, closed window / unpublished exam, duplicate application, city-preference validation, ineligible cannot proceed, age + attempt failures, manual review approval, rule-version change, DigiLocker document failures, zero-fee waiver |
| `PaymentFlowTest` | idempotent orders, failed → retry → success, duplicate webhooks (single charge), receipt, refund, reconciliation, missing callback + status enquiry, pending, forged signature, tampered amount, cancel + retry, idempotency-key reuse |
| `PaperSelectionTest` | paper required / max / unknown / duplicate, fee per paper, fee reset on change, papers locked after payment |
| `StaffAccessTest`, `QuestionBankTest`, `PaperVaultTest`, `ReleaseAndExportTest`, `VaultCryptoTest` | SA2: onboarding, RBAC, maker-checker, question types, moderation, translations, blueprints, assembly, encryption and tampering, k-of-n release, SA3/SA4 contracts |
| `AdminExamConfigTest` | updating an exam unchanged / in place (documents, fee rules, cities), immutable code, duplicate fee codes |
| `NotificationTest` | templates, delivery failure, retries, give-up, manual retry, dev outbox |
| `ArchitectureTest` | SA1 uses only `sa4.gateway.api`; SA2 uses only the SA1 contract `sa1.examconfig.api`; SA2 strict layers |

