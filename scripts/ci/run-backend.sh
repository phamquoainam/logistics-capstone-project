#!/usr/bin/env bash
set -euo pipefail
mode="${1:?Expected architecture, h2 or postgres}"
case "$mode" in architecture|h2|postgres) ;; *) exit 2 ;; esac
partition="${2:-}"
if [[ "$#" -gt 2 || ( -n "$partition" && "$mode" != postgres ) ]]; then
  echo 'FAIL: PostgreSQL partition requires PostgreSQL verification'; exit 2
fi
case "$partition" in ''|primary|identity) ;; *) echo 'FAIL: unknown PostgreSQL partition'; exit 2 ;; esac
maven_input_mode="${MAVEN_INPUT_MODE:-verified-cache}"
case "$maven_input_mode" in
  cold|verified-cache) ;;
  *) echo 'FAIL: unknown public Maven input mode'; exit 2 ;;
esac
if [[ "$maven_input_mode" == cold && "${PUBLIC_MAVEN_HIT:-}" == true ]]; then
  echo 'FAIL: cold verification cannot restore cached Maven inputs'; exit 2
fi
printf 'MAVEN_INPUT_MODE=%s\n' "$maven_input_mode"
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
: "${RUNNER_TEMP:?Provide an isolated temporary directory}"
export MAVEN_USER_HOME="$RUNNER_TEMP/d1-05-maven"
if [[ -d "$MAVEN_USER_HOME" ]] && [[ -n "$(ls -A "$MAVEN_USER_HOME")" ]]; then
  echo 'FAIL: clean-runner Maven home must be empty'; exit 1
fi
private="$RUNNER_TEMP/d1-05-private"
public="$RUNNER_TEMP/d1-05-reports"
mkdir -p "$private" "$public" "$MAVEN_USER_HOME"
chmod 700 "$private" "$MAVEN_USER_HOME"
cd "$root/app/backend"
java --version > "$private/java-version.txt" 2>&1
grep -Eq '^(openjdk|java) 21[.]' "$private/java-version.txt" || { echo 'FAIL: Java 21 required'; exit 1; }
# Bootstrap capture is private, bounded when classified, and never an artifact.
bootstrap_log="$private/maven-version.txt"
(umask 077; set -o noclobber; : > "$bootstrap_log")
trap 'rm -f -- "$bootstrap_log" 2>/dev/null' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM
phase_started=$SECONDS
if bash ./mvnw --version > "$bootstrap_log" 2>&1; then
  :
else
  bootstrap_rc=$?
  printf 'CI_PHASE_TIMING phase=WRAPPER_BOOTSTRAP elapsed_seconds=%d exit_code=%d\n' "$((SECONDS - phase_started))" "$bootstrap_rc"
  if ! python3 - "$bootstrap_log" "$bootstrap_rc" 2>/dev/null <<'BOOTSTRAP_DIAGNOSTIC'
import os, re, sys
category = 'UNKNOWN'
downloads = set()
http_statuses = set()
try:
    with open(sys.argv[1], 'rb') as source:
        captured = source.read(65537)
    if len(captured) <= 65536:
        lines = captured.decode('utf-8', errors='replace').splitlines()
        # Only literal failures emitted by the tracked wrapper; never infer from rc alone.
        signatures = {
            'DOWNLOAD_FAILED': (r'(?:wget|curl): Failed to fetch \S+',),
            'EXTRACT_FAILED': (r'failed to unzip', r'failed to untar',
                               r'Could not find Maven distribution directory in extracted archive'),
            'FILESYSTEM_FAILED': (r'cannot create temp dir', r'fail to move MAVEN_HOME'),
            'JAVA_CONFIG_FAILED': (r'The JAVA_HOME environment variable is not defined correctly, so mvnw cannot run\.',
                                   r'The java/javac command does not exist in PATH nor is JAVA_HOME set, so mvnw cannot run\.'),
            'EXEC_FAILED': (r'cannot exec \S+',),
        }
        matches = {name for name, patterns in signatures.items()
                   if any(re.fullmatch(pattern, line) for pattern in patterns for line in lines)}
        if len(matches) == 1:
            category = matches.pop()
        downloads = {match.groups() for line in lines
                     if (match := re.fullmatch(r'MVNW_DOWNLOAD_FAILURE client=(WGET|CURL) exit_code=([1-9][0-9]{0,2})', line))
                     and int(match.group(2)) <= 255}
        http_statuses = {match.group(1) for line in lines
                         if (match := re.fullmatch(r'MVNW_DOWNLOAD_HTTP_STATUS client=CURL status=([45][0-9]{2})', line))}
except (OSError, ValueError):
    pass
runner_os = os.environ.get('RUNNER_OS', 'UNKNOWN')
runner_arch = os.environ.get('RUNNER_ARCH', 'UNKNOWN')
runner_os = runner_os if runner_os in {'Linux', 'Windows', 'macOS'} else 'UNKNOWN'
runner_arch = runner_arch if runner_arch in {'X64', 'X86', 'ARM', 'ARM64'} else 'UNKNOWN'
print('MAVEN_BOOTSTRAP_DIAGNOSTIC stage=WRAPPER_VERSION exit_code=' + str(int(sys.argv[2]))
      + ' category=' + category + ' runner_os=' + runner_os + ' runner_arch=' + runner_arch)
# Fixed labels/numbers only; no raw client messages, endpoints or credentials.
if category == 'DOWNLOAD_FAILED' and 0 < len(downloads) <= 2 and len({v[0] for v in downloads}) == len(downloads):
    kinds = {
        'WGET': {2: 'ARGUMENT_FAILED', 3: 'FILESYSTEM_FAILED', 4: 'NETWORK_FAILURE',
                 5: 'TLS_VALIDATION_FAILED', 6: 'AUTHENTICATION_FAILED',
                 7: 'PROTOCOL_ERROR', 8: 'SERVER_RESPONSE_ERROR'},
        'CURL': {3: 'ARGUMENT_FAILED', 5: 'PROXY_RESOLUTION_FAILED', 6: 'DNS_FAILED',
                 7: 'CONNECT_FAILED', 22: 'HTTP_ERROR', 23: 'FILESYSTEM_FAILED',
                 28: 'TRANSFER_TIMEOUT', 35: 'TLS_HANDSHAKE_FAILED',
                 47: 'REDIRECT_LIMIT', 51: 'TLS_VALIDATION_FAILED', 60: 'TLS_VALIDATION_FAILED'},
    }
    for client, code in sorted(downloads):
        print('MAVEN_DOWNLOAD_DIAGNOSTIC client=' + client + ' exit_code=' + code
              + ' category=' + kinds[client].get(int(code), 'OTHER_FAILURE'))
    if ('CURL', '22') in downloads and len(http_statuses) == 1:
        status = next(iter(http_statuses))
        kind = {401: 'AUTHENTICATION_REQUIRED', 403: 'FORBIDDEN', 404: 'NOT_FOUND',
                408: 'REQUEST_TIMEOUT', 429: 'RATE_LIMITED'}.get(int(status),
                'SERVER_ERROR' if status.startswith('5') else 'OTHER_HTTP_ERROR')
        print('MAVEN_HTTP_DIAGNOSTIC client=CURL status_code=' + status + ' category=' + kind)
BOOTSTRAP_DIAGNOSTIC
  then
    printf 'MAVEN_BOOTSTRAP_DIAGNOSTIC stage=WRAPPER_VERSION exit_code=%s category=UNKNOWN runner_os=UNKNOWN runner_arch=UNKNOWN\n' "$bootstrap_rc"
  fi
  exit "$bootstrap_rc"
fi
printf 'CI_PHASE_TIMING phase=WRAPPER_BOOTSTRAP elapsed_seconds=%d exit_code=0\n' "$((SECONDS - phase_started))"
grep -q 'Apache Maven 3.10.0' "$bootstrap_log" || { echo 'FAIL: Maven 3.10.0 required'; exit 1; }
rm -f -- "$bootstrap_log"
trap - EXIT HUP INT TERM
echo 'Java 21 / Maven Wrapper 3.10.0 verified with a fresh Maven home'
if [[ "${PUBLIC_MAVEN_HIT:-}" == true ]]; then
  bash "$root/scripts/ci/maven-public.sh" "$RUNNER_TEMP/argopost-public-maven" "$MAVEN_USER_HOME/repository"
fi
# Tolerate one additional transient artifact fetch failure with a bounded wait.
args=(-B -ntp -Dstyle.color=never --settings "$root/scripts/ci/maven-settings.xml"
      "-Dmaven.repo.local=$MAVEN_USER_HOME/repository" -Ddebug=false -Dtrace=false
      -Daether.transport.http.retryHandler.count=4
      -Daether.transport.http.retryHandler.intervalMax=30000)
case "$mode" in
  architecture) args+=('-Dtest=ArchitectureTests,ArchitectureNegativeFixtureTests') ;;
  postgres)
    args+=(-Ddemo.test.database=postgres -Ptestcontainers-postgres)
    if [[ -n "$partition" ]]; then
      selector="$(python3 -B "$root/scripts/ci/postgres-partitions.py" selector "$partition")"
      args+=("-Dtest=$selector")
    fi
    export TASK_C_PRIVATE_DIRECTORY="$private"
    export TESTCONTAINERS_RYUK_DISABLED=false
    export TESTCONTAINERS_RYUK_CONTAINER_PRIVILEGED=false
    export TESTCONTAINERS_REUSE_ENABLE=false
    export TESTCONTAINERS_CHECKS_DISABLE=false
    export TESTCONTAINERS_HOST_OVERRIDE=127.0.0.1
    ;;
esac
code=0
# Build the same-checkout Main artifact for automatic COD assignment tests.
# This is preparation only; every mandatory test still runs in clean verify.
if [[ "$mode" == postgres ]]; then
  phase_started=$SECONDS
  if bash ./mvnw "${args[@]}" -DskipTests clean package > "$private/main-artifact.log" 2>&1; then
    cp -- target/backend-0.0.1-SNAPSHOT.jar "$private/backend-main.jar"
    args+=(-Dtest.pod.full-application=true "-Dtest.pod.full-application-jar=$private/backend-main.jar")
  else
    code=$?
  fi
  printf 'CI_PHASE_TIMING phase=MAIN_ARTIFACT elapsed_seconds=%d exit_code=%d\n' "$((SECONDS - phase_started))" "$code"
fi
phase_started=$SECONDS
if [[ "$code" == 0 ]]; then
  if bash ./mvnw "${args[@]}" clean verify > "$private/maven.log" 2>&1; then code=0; else code=$?; fi
else
  # Keep the failed preparation visible to the existing bounded private-log
  # classifier. Neither log is streamed or uploaded, and verification stays failed.
  cp -- "$private/main-artifact.log" "$private/maven.log"
fi
printf 'CI_PHASE_TIMING phase=MAVEN_CLEAN_VERIFY elapsed_seconds=%d exit_code=%d\n' "$((SECONDS - phase_started))" "$code"
phase_started=$SECONDS
# MockMvc failure diagnostics can contain bearer tokens. Never stream or upload raw logs/XML.
if [[ -n "$partition" ]]; then
  if ! python3 -B "$root/scripts/ci/postgres-partitions.py" verify-lane "$partition" \
    --source target/surefire-reports --output "$public" --maven-exit "$code"; then code=1; fi
elif ! python3 "$root/scripts/ci/verify-reports.py" --source target/surefire-reports \
  --output "$public" --mode "$mode" --maven-exit "$code"; then code=1; fi
if ! python3 - "$private" <<'PY'
import os, sys
from pathlib import Path
log = '\n'.join(path.read_text(encoding='utf-8', errors='replace')
                for path in Path(sys.argv[1]).glob('*.log'))
leak = any(value and value in log for key, value in os.environ.items()
           if key.startswith('PG_TEST_') and 'PASSWORD' in key)
print('Temporary database credential log audit: ' + ('FAIL' if leak else 'PASS'))
raise SystemExit(1 if leak else 0)
PY
then code=1; fi
if [[ "$mode" == postgres ]]; then
  if ! python3 - "$root/scripts/ci/verify-reports.py" "$private" "$public" "$partition" <<'PY'
import importlib.util, sys
from pathlib import Path
spec = importlib.util.spec_from_file_location('reports', sys.argv[1])
reports = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reports)
private, public = Path(sys.argv[2]), Path(sys.argv[3])
paths = [*private.glob('*.log'), *Path('target/surefire-reports').glob('*'), *public.glob('*')]
ok = reports.audit_task_c_credentials(private / 'task-c-secrets.txt', paths)
print('Generated Testcontainers credential privacy audit: ' + ('PASS' if ok else 'FAIL'))
if sys.argv[4] == 'identity':
    cleanup = reports.audit_task_c_cleanup(private / 'task-c-runtime.txt', identity_only=True)
else:
    cleanup = reports.audit_task_c_cleanup(private / 'task-c-runtime.txt')
print('Testcontainers owned resource cleanup audit: ' + ('PASS' if cleanup else 'FAIL'))
raise SystemExit(0 if ok and cleanup else 1)
PY
  then code=1; fi
fi
if [[ "$code" != 0 ]]; then echo 'FAIL: private Maven diagnostics retained on runner; raw logs are not artifacts'; fi
printf 'CI_PHASE_TIMING phase=REPORT_PRIVACY_CLEANUP_AUDITS elapsed_seconds=%d exit_code=%d\n' "$((SECONDS - phase_started))" "$code"
exit "$code"
