#!/usr/bin/env bash
# End-to-end API smoke test of the complete M1 candidate journey against a running backend
# (dev profile with mock providers). Usage: scripts/e2e-smoke.sh [baseUrl] [identityNumber]
set -euo pipefail
BASE=${1:-http://localhost:8080}
ID=${2:-999900000001}
SUFFIX=$RANDOM
MOBILE="98$(printf '%08d' $((RANDOM * 3)))"
EMAIL="smoke.$SUFFIX@example.test"
PASS='Smoke@Test123'
J='Content-Type: application/json'
step() { printf '\n\033[1m== %s\033[0m\n' "$*"; }

step "1. Start registration + mock Aadhaar OTP"
REG=$(curl -sf -X POST "$BASE/api/registration" -H "$J" \
  -d "{\"mobile\":\"$MOBILE\",\"email\":\"$EMAIL\",\"identityNumber\":\"$ID\",\"consentToVerification\":true}")
echo "$REG" | jq '{registrationId,status,maskedMobile,devHint}'
RID=$(echo "$REG" | jq -r .registrationId)

step "2. Verify OTP"
curl -sf -X POST "$BASE/api/registration/$RID/verify-otp" -H "$J" -d '{"otp":"123456"}' | jq '{status,maskedIdentityRef,verificationRef}'

step "3. DigiLocker consent (mock consent screen: ALLOW) + callback"
AUTH=$(curl -sf -X POST "$BASE/api/registration/$RID/digilocker/authorize")
STATE=$(echo "$AUTH" | jq -r .state); REQ=$(echo "$AUTH" | jq -r .authorizationUrl | awk -F/ '{print $NF}')
CODE=$(curl -sf -X POST "$BASE/mock-gateway/digilocker/requests/$REQ/decision" -H "$J" -d '{"decision":"ALLOW"}' | jq -r .code)
curl -sf -X POST "$BASE/api/registration/$RID/digilocker/callback" -H "$J" -d "{\"state\":\"$STATE\",\"code\":\"$CODE\"}" | jq '{status,profile}'

step "4. Confirm profile -> NEID"
DONE=$(curl -sf -X POST "$BASE/api/registration/$RID/complete" -H "$J" \
  -d "{\"confirmProfile\":true,\"category\":\"GEN\",\"pwd\":false,\"password\":\"$PASS\",\"acceptTerms\":true,\"notificationConsent\":true}")
echo "$DONE" | jq .
NEID=$(echo "$DONE" | jq -r .neid)

step "5. Login with NEID (no eKYC repeated)"
TOKEN=$(curl -sf -X POST "$BASE/api/auth/login" -H "$J" -d "{\"loginId\":\"$NEID\",\"password\":\"$PASS\"}" | jq -r .token)
A="Authorization: Bearer $TOKEN"

step "6. Catalogue + create application (CUET-UG-27)"
EXAM=$(curl -sf "$BASE/api/exams" | jq -r '.[] | select(.code=="CUET-UG-27") | .id')
APP=$(curl -sf -X POST "$BASE/api/applications" -H "$A" -H "$J" -d "{\"examId\":$EXAM,\"examLanguage\":\"English\",\"declaredQualification\":\"CLASS_12\"}")
APPID=$(echo "$APP" | jq -r .id); echo "application id $APPID, next=$(echo "$APP" | jq -r .nextStep)"

step "7. DigiLocker documents"
AUTH=$(curl -sf -X POST "$BASE/api/applications/$APPID/documents/authorize" -H "$A")
STATE=$(echo "$AUTH" | jq -r .state); REQ=$(echo "$AUTH" | jq -r .authorizationUrl | awk -F/ '{print $NF}')
CODE=$(curl -sf -X POST "$BASE/mock-gateway/digilocker/requests/$REQ/decision" -H "$J" -d '{"decision":"ALLOW"}' | jq -r .code)
curl -sf -X POST "$BASE/api/applications/$APPID/documents/callback" -H "$A" -H "$J" -d "{\"state\":\"$STATE\",\"code\":\"$CODE\"}" \
  | jq '[.documents[] | {docType, percentage, verificationStatus}]'

step "8. Eligibility"
EL=$(curl -sf -X POST "$BASE/api/applications/$APPID/eligibility" -H "$A")
echo "$EL" | jq '{status, eligibility: {outcome: .eligibility.outcome, ruleVersionNo: .eligibility.ruleVersionNo, results: [.eligibility.results[] | "\(.outcome): \(.detail)"]}}'

step "9. City preferences"
CITIES=$(echo "$EL" | jq -c '[.availableCities[0:3][] | .id]')
curl -sf -X PUT "$BASE/api/applications/$APPID/city-preferences" -H "$A" -H "$J" -d "{\"cityIds\":$CITIES}" | jq '[.cityPreferences[] | "\(.priority). \(.cityName)"]'

step "10. Fee"
curl -sf -X POST "$BASE/api/applications/$APPID/fee" -H "$A" | jq '.fee | {baseFee, finalFee, appliedRule}'

step "11. Payment order + MockPay checkout (UPI success) + webhook"
ORDER=$(curl -sf -X POST "$BASE/api/applications/$APPID/payments" -H "$A" -H "Idempotency-Key: smoke-$SUFFIX-1")
OREF=$(echo "$ORDER" | jq -r .orderRef); POID=$(echo "$ORDER" | jq -r .providerOrderId)
echo "order $OREF amount Rs $(echo "$ORDER" | jq -r .amount)"
curl -sf -X POST "$BASE/mock-gateway/payments/orders/$POID/pay" -H "$J" -d '{"method":"UPI","outcome":"SUCCESS","webhookMode":"DUPLICATE"}' | jq -c .
for i in 1 2 3 4 5 6; do sleep 1; S=$(curl -sf "$BASE/api/payments/$OREF" -H "$A" | jq -r .status); [ "$S" = "PAID" ] && break; done
curl -sf "$BASE/api/payments/$OREF" -H "$A" | jq '{status, receiptNumber, transactions: (.transactions | length)}'

step "12. Submit"
curl -sf -X POST "$BASE/api/applications/$APPID/submit" -H "$A" \
  | jq '{applicationNumber, neid, status, paymentStatus, submittedAt, cities: [.cityPreferences[].cityName]}'
echo; echo "SMOKE TEST PASSED (NEID $NEID)"
