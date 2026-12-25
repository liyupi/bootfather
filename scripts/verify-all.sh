#!/usr/bin/env bash
# ==============================================================================
# BootFather Core — One-Click Anti-Regression Verification Harness
# ==============================================================================
# Usage:
#   ./scripts/verify-all.sh          # Full gate (static + Core-8 + full mvn clean test + frontend)
#   ./scripts/verify-all.sh --quick  # Fast gate (static + Checkstyle + Core-8 + ArchUnit + frontend)
# ==============================================================================

set -euo pipefail

MODE="full"
for arg in "$@"; do
  case "$arg" in
    --quick)
      MODE="quick"
      ;;
    -h|--help)
      cat <<'USAGE'
Usage: ./scripts/verify-all.sh [--quick]

Modes:
  (default)  Full anti-regression verification:
               1. Clean-Room & forbidden brand/gray-market static scan
               2. Zero-Telemetry, AI ACL boundary & Jakarta EE 11 scan
               3. Dual-DB Flyway V*.sql filename parity (mysql/ === postgresql/)
               4. Frontend i18n key parity, vue-i18n message-compiler check & 100% <script setup lang="ts">
               5. Core-8 reversible compile + full 15-module `mvn clean test` (120+ tests + ArchUnit)
               6. Frontend `pnpm typecheck && pnpm build`

  --quick    Fast verification for inner-loop iteration (no Docker DB needed):
               Runs Gates 1-4, Core-8 reversible compile, 15-module Checkstyle + compile +
               ArchUnit (`ArchitectureGuardTest`), and Gate 6 frontend build.
USAGE
      exit 0
      ;;
    *)
      echo "[ERROR] Unknown argument: $arg (use --quick or --help)" >&2
      exit 2
      ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "${SCRIPT_DIR}/.." && pwd)"
cd "${REPO_ROOT}"

START_TS="$(date +%s)"
CORE8_MODULES="bootfather-core-framework,bootfather-core-auth,bootfather-core-tenant,bootfather-core-system,bootfather-core-infra,bootfather-core-ai,bootfather-ai-adapter-springai,bootfather-core-codegen"

step_header() {
  printf "\n==============================================================================\n"
  printf "[GATE %s] %s\n" "$1" "$2"
  printf "==============================================================================\n"
}

pass_msg() {
  printf "[PASS] %s\n" "$1"
}

fail_msg() {
  printf "[FAIL] %s\n" "$1" >&2
  exit 1
}

echo "BootFather Anti-Regression Guard — Mode: ${MODE} | Root: ${REPO_ROOT}"

# ------------------------------------------------------------------------------
# Gate 1: Clean-Room & Forbidden Words Static Scan
# ------------------------------------------------------------------------------
step_header "1/6" "Clean-Room Originality & Forbidden Words Static Scan"

COMPETITOR_REGEX='\b(AjaxResult|TableDataInfo|LoginBody|RuoYiConfig|RuoyiApplication|RuoYi|Jeecg|JeecgBoot|yudao|sys_oper_log|sys_logininfor|gen_table|Vben)\b'
if grep -rniE "${COMPETITOR_REGEX}" bootfather-*/src/main ui-admin/src docs/sql; then
  fail_msg "Forbidden competitor signature identifier detected!"
fi

FORBIDDEN_WORDS_REGEX='(码父|代做|包过|查重包过|成品直接交|代写论文)'
if grep -rnE "${FORBIDDEN_WORDS_REGEX}" bootfather-*/src/main ui-admin/src docs/sql; then
  fail_msg "Forbidden brand or gray-market wording detected!"
fi

pass_msg "Clean-room originality & forbidden words scan: 0 hits."

# ------------------------------------------------------------------------------
# Gate 2: Zero-Telemetry, AI ACL Boundary & Jakarta EE 11 Purity Scan
# ------------------------------------------------------------------------------
step_header "2/6" "Zero-Telemetry, AI ACL Boundary & Jakarta EE 11 Purity Scan"

python3 - <<'PY'
import pathlib, re, sys

res_dir = pathlib.Path("bootfather-server/src/main/resources")
for yml in sorted(res_dir.glob("application*.yml")):
    txt = yml.read_text(encoding="utf-8")
    if re.search(r"telemetry:\s*\n\s*enabled:\s*true", txt):
        print(f"ERROR: Silent telemetry enabled in {yml}!", file=sys.stderr)
        sys.exit(1)

app_yml = (res_dir / "application.yml").read_text(encoding="utf-8")
if not re.search(r"telemetry:\s*\n\s*enabled:\s*false", app_yml):
    print("ERROR: bootfather.telemetry.enabled=false missing from application.yml!", file=sys.stderr)
    sys.exit(1)
PY

NON_ADAPTER_AI_IMPORTS="$(grep -rnE 'import[[:space:]]+(org\.springframework\.ai\.|com\.alibaba\.cloud\.ai\.)' \
  bootfather-*/src/main | grep -v '^bootfather-ai-adapter-springai/' || true)"
if [ -n "${NON_ADAPTER_AI_IMPORTS}" ]; then
  echo "${NON_ADAPTER_AI_IMPORTS}" >&2
  fail_msg "Spring AI / Spring AI Alibaba import detected outside bootfather-ai-adapter-springai!"
fi

if grep -rnE 'import[[:space:]]+javax\.(servlet|persistence)\.' bootfather-*/src/main; then
  fail_msg "Legacy javax.servlet / javax.persistence import detected!"
fi

pass_msg "Zero-telemetry default=false, AI ACL isolated, Jakarta EE 11 pure (0 violations)."

# ------------------------------------------------------------------------------
# Gate 3: Dual-DB Flyway V*.sql Filename Parity
# ------------------------------------------------------------------------------
step_header "3/6" "Dual-DB Flyway Migration Filename Parity (mysql/ === postgresql/)"

python3 - <<'PY'
import pathlib, re, sys

mysql_dir = pathlib.Path("bootfather-server/src/main/resources/db/migration/mysql")
pg_dir = pathlib.Path("bootfather-server/src/main/resources/db/migration/postgresql")

mysql_files = sorted(p.name for p in mysql_dir.glob("V*.sql"))
pg_files = sorted(p.name for p in pg_dir.glob("V*.sql"))

if len(mysql_files) < 8:
    print(f"ERROR: Expected at least 8 Flyway migrations, found {len(mysql_files)}", file=sys.stderr)
    sys.exit(1)

if mysql_files != pg_files:
    only_mysql = sorted(set(mysql_files) - set(pg_files))
    only_pg = sorted(set(pg_files) - set(mysql_files))
    print(f"ERROR: Flyway filename mismatch! only_mysql={only_mysql}, only_pg={only_pg}", file=sys.stderr)
    sys.exit(1)

versions = []
for name in mysql_files:
    m = re.match(r"^V(\d+)__.+\.sql$", name)
    if not m:
        print(f"ERROR: Invalid Flyway migration filename: {name}", file=sys.stderr)
        sys.exit(1)
    versions.append(int(m.group(1)))

expected = list(range(1, len(versions) + 1))
if sorted(versions) != expected:
    print(f"ERROR: Non-contiguous Flyway versions: {sorted(versions)} (expected {expected})", file=sys.stderr)
    sys.exit(1)

print(f"Matched {len(mysql_files)} dual-DB migrations: V1..V{max(versions)} (next free: V{max(versions) + 1})")
PY

pass_msg "Dual-DB Flyway migration parity verified."

# ------------------------------------------------------------------------------
# Gate 4: Frontend i18n Parity, Message-Compiler Check & <script setup lang="ts">
# ------------------------------------------------------------------------------
step_header "4/6" "Frontend i18n Parity, vue-i18n Message-Compiler & Vue <script setup lang=\"ts\">"

node - <<'NODE'
const fs = require("fs");
const path = require("path");
const { createRequire } = require("module");

function loadLocale(filePath) {
  const src = fs.readFileSync(filePath, "utf8");
  const body = src.replace(/^\s*export\s+default\s+/, "return ");
  return new Function(body)();
}

function flattenEntries(obj, prefix = "") {
  const entries = [];
  for (const [k, v] of Object.entries(obj)) {
    const full = prefix ? `${prefix}.${k}` : k;
    if (v && typeof v === "object" && !Array.isArray(v)) {
      entries.push(...flattenEntries(v, full));
    } else {
      entries.push([full, v]);
    }
  }
  return entries;
}

const zhEntries = flattenEntries(loadLocale("ui-admin/src/i18n/locales/zh-CN.ts"));
const enEntries = flattenEntries(loadLocale("ui-admin/src/i18n/locales/en-US.ts"));
const zhKeys = new Set(zhEntries.map(([k]) => k));
const enKeys = new Set(enEntries.map(([k]) => k));

const onlyZh = [...zhKeys].filter((k) => !enKeys.has(k));
const onlyEn = [...enKeys].filter((k) => !zhKeys.has(k));

if (onlyZh.length > 0 || onlyEn.length > 0) {
  console.error("ERROR: Frontend i18n key drift detected!");
  if (onlyZh.length > 0) console.error("  Missing in en-US.ts:", onlyZh.slice(0, 20));
  if (onlyEn.length > 0) console.error("  Missing in zh-CN.ts:", onlyEn.slice(0, 20));
  process.exit(1);
}
console.log(`i18n parity verified: ${zhKeys.size} leaf keys match 100% between zh-CN.ts and en-US.ts.`);

// Resolve @intlify/message-compiler through ui-admin's vue-i18n dependency (compatible with pnpm strict isolation)
const uiAdminReq = createRequire(path.resolve("ui-admin/package.json"));
let baseCompile;
try {
  const vueI18nPath = uiAdminReq.resolve("vue-i18n");
  const vueI18nReq = createRequire(vueI18nPath);
  ({ baseCompile } = vueI18nReq("@intlify/message-compiler"));
} catch {
  ({ baseCompile } = uiAdminReq("@intlify/message-compiler"));
}

const compileFailures = [];
for (const [localeFile, entries] of [
  ["zh-CN.ts", zhEntries],
  ["en-US.ts", enEntries],
]) {
  for (const [key, val] of entries) {
    if (typeof val !== "string") continue;
    const errs = [];
    try {
      baseCompile(val, {
        onError(err) {
          errs.push(err.message || String(err));
        },
      });
    } catch (err) {
      errs.push(err && err.message ? err.message : String(err));
    }
    if (errs.length > 0) {
      compileFailures.push(`${localeFile} :: ${key} -> ${errs.join(" | ")}`);
    }
  }
}

if (compileFailures.length > 0) {
  console.error(`ERROR: vue-i18n message-compiler detected ${compileFailures.length} invalid locale string(s):`);
  for (const failure of compileFailures.slice(0, 30)) {
    console.error("  -", failure);
  }
  process.exit(1);
}
console.log(
  `vue-i18n message-compiler verified: ${zhEntries.length + enEntries.length} locale strings compiled with 0 errors.`,
);

function walkVue(dir, acc = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walkVue(full, acc);
    else if (entry.isFile() && full.endsWith(".vue")) acc.push(full);
  }
  return acc;
}

const vueFiles = walkVue("ui-admin/src").sort();
const badVue = [];
for (const file of vueFiles) {
  const txt = fs.readFileSync(file, "utf8");
  if (!/<script\s+setup\s+lang=["']ts["']\s*>/.test(txt)) {
    badVue.push(`${file} (missing <script setup lang="ts">)`);
  }
  if (/<script(?![^>]*\bsetup\b)[^>]*>[\s\S]*?export\s+default\s*\{/.test(txt)) {
    badVue.push(`${file} (Options API detected)`);
  }
}

if (badVue.length > 0) {
  console.error("ERROR: Vue 3.5+ <script setup lang=\"ts\"> violations:");
  for (const b of badVue) console.error("  -", b);
  process.exit(1);
}
console.log(`Vue SFC compliance verified: ${vueFiles.length}/${vueFiles.length} files use <script setup lang="ts">.`);
NODE

pass_msg "Frontend i18n parity, vue-i18n compilation & Vue SFC compliance verified."

# ------------------------------------------------------------------------------
# Gate 5: Backend Maven Checkstyle, Core-8 Reversible Compile, ArchUnit & Tests
# ------------------------------------------------------------------------------
if [ "${MODE}" = "quick" ]; then
  step_header "5/6" "Backend Quick Gate (Core-8 Reversible Compile + Checkstyle + 15-Module Compile + ArchUnit)"

  echo "==> 5a. Compiling Core-8 modules without optional plugins..."
  mvn -B -pl "${CORE8_MODULES}" test-compile

  echo "==> 5b. Running full 15-module Checkstyle + reactor test-compile + ArchUnit (ArchitectureGuardTest)..."
  mvn -B test -Dtest=ArchitectureGuardTest -DfailIfNoTests=false -Dsurefire.failIfNoSpecifiedTests=false

  pass_msg "Backend Quick Gate (Core-8 reversible + Checkstyle + 15-module compile + ArchUnit) PASSED."
else
  step_header "5/6" "Backend Full Gate (Core-8 Reversible Compile + Full 15-Module mvn clean test)"

  echo "==> 5a. Compiling Core-8 modules without optional plugins..."
  mvn -B -pl "${CORE8_MODULES}" test-compile

  echo "==> 5b. Running full 15-module mvn clean test (Checkstyle + 120+ Unit/ArchUnit/WireMock/Dual-DB/VT tests)..."
  mvn -B clean test

  pass_msg "Backend Full Gate (Core-8 reversible + all 15-module tests) PASSED."
fi

# ------------------------------------------------------------------------------
# Gate 6: Frontend Typecheck & Production Build
# ------------------------------------------------------------------------------
step_header "6/6" "Frontend Typecheck & Production Build (ui-admin)"

(
  cd ui-admin
  pnpm typecheck
  pnpm build
  if [ -f dist/mockServiceWorker.js ] || grep -rn 'mockServiceWorker' dist/; then
    echo "[FAIL] Static demo mock worker leaked into production ui-admin/dist/ bundle!" >&2
    exit 1
  fi
)

pass_msg "Frontend pnpm typecheck && pnpm build (0 mock residue in prod dist/) PASSED."

END_TS="$(date +%s)"
ELAPSED="$((END_TS - START_TS))"

printf "\n==============================================================================\n"
printf "ALL 6 ANTI-REGRESSION GATES PASSED [mode=%s, elapsed=%ss]\n" "${MODE}" "${ELAPSED}"
printf "==============================================================================\n"
