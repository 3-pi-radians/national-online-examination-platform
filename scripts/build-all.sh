#!/usr/bin/env bash
# Builds the React frontend, bundles it into the Spring Boot jar and runs all backend tests.
# Result: backend/target/noep-backend-1.0.0.jar serving UI + API on http://localhost:8080
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT/frontend"
npm ci --no-audit --no-fund
npm run build
rm -rf "$ROOT/backend/src/main/resources/static"
mkdir -p "$ROOT/backend/src/main/resources/static"
cp -R dist/. "$ROOT/backend/src/main/resources/static/"
cd "$ROOT/backend"
mvn -q package
echo "Built $ROOT/backend/target/noep-backend-1.0.0.jar"
