"""One isolated targeted reproduction after combined observer setup failure; source unchanged."""
from pathlib import Path
import datetime
import hashlib
import json
import os
import subprocess
import sys
import time
import uuid

root = Path('D:/TLCN/e-logistic')
work = root / '.demo/nam-s1-facility-diagnostics'
tools = root / '.demo/t1-nam-20261129/s1-real-e2e'
source = '4480ec7b9d8530b63b687c56e80b04a2e67bf942'
personal = '6892ea8aac4fa507c965bd9373dfedcf69b428e9'
station = '9a7caaa3033c11b6039325cc59e6ad64e8840e72'
baseline = '4288abcadf60a6cb7ffdf78d97e4aef68e31e3bd'
execution = str(uuid.uuid4())
private = root / '.demo/nam-s1-real-e2e-evidence' / ('run-' + execution)

def git(*args):
    return subprocess.check_output(['git', '-C', str(work), *args]).decode().strip()

def digest_tree(path):
    digest = hashlib.sha256()
    for p in sorted(path.rglob('*')):
        if p.is_file():
            digest.update(p.relative_to(path).as_posix().encode() + b'\0' + hashlib.sha256(p.read_bytes()).digest())
    return digest.hexdigest()

assert git('rev-parse', 'HEAD') == source and not git('status', '--short')
manifest_path = 'app/backend/src/test/java/com/elogistic/backend/identity/internal/infrastructure/S003CustomerBrowserRuntime.java'
assert git('diff', '--name-only', baseline, source, '--', 'app/backend').splitlines() == [manifest_path]
assert not git('diff', '--name-only', baseline, source, '--', 'app/backend/src/main', 'contracts', 'specs', '.github')
original_manifest = subprocess.check_output(['git', '-C', str(work), 'show', baseline + ':' + manifest_path]).decode().replace('\r\n', '\n')
current_manifest = (work / manifest_path).read_text(encoding='utf-8')
added_item = '"organization team self permissions and invitation lifecycle use real HTTPS without Carrier writes", '
assert current_manifest.count(added_item) == 1 and current_manifest.replace(added_item, '', 1) == original_manifest

for reference, files in [(personal, ['app/frontend/web/src/main.tsx', 'app/frontend/web/src/customer/ShippingDrafts.tsx']),
                         (station, ['app/frontend/web/src/customer/StationOperations.tsx', 'app/frontend/web/runtime-tests/operations-entry.spec.ts'])]:
    assert not git('diff', '--name-only', reference, source, '--', *files)
private.mkdir()
docker = Path(os.environ['LOCALAPPDATA']) / 'Programs/DockerDesktop/resources/bin/docker.exe'
host = subprocess.check_output([str(docker), 'context', 'inspect', '--format', '{{.Endpoints.docker.Host}}']).decode().strip()
assert host.startswith('npipe://')
env = os.environ.copy()
assert not env.get('NODE_OPTIONS')
env.update({'PATH': str(docker.parent) + os.pathsep + env['PATH'], 'DOCKER_HOST': host,
            'TESTCONTAINERS_HOST_OVERRIDE': '127.0.0.1', 'TESTCONTAINERS_RYUK_DISABLED': 'false',
            'TESTCONTAINERS_RYUK_CONTAINER_PRIVILEGED': 'false', 'TESTCONTAINERS_REUSE_ENABLE': 'false',
            'TESTCONTAINERS_CHECKS_DISABLE': 'false', 'TASK_C_EXECUTION_ID': execution,
            'TASK_C_PRIVATE_DIRECTORY': str(private), 'V1B_CAPTURE_OWNED_PG18': '1',
            'FACILITY_BOUNDED_DIAGNOSTICS': '1', 'S1_REAL_ACCEPTANCE': 'true', 'S1_SOURCE_SHA': source, 'S1_FRONTEND_BUILD_SHA': source,
            'S1_BACKEND_BUILD_SHA': baseline, 'S1_TEST_HARNESS_SHA': source})
mode = sys.argv[1]
assert mode in ('personal', 'customer')
tests = 'IdentityGrantApplicationTests#' + ('nwsRealHttpsBrowserAndPostgres' if mode == 'personal' else 'customerEntryBrowserUsesActualHttpsPostgresAndSmtp')
metadata = {'execution': execution, 'sourceSha': source, 'personalSource': personal, 'stationSource': station,
            'backendSource': baseline, 'frontendArtifactBuildSource': 'a81bce427af88e4129aab1e715df56936ebe9fe6', 'frontendArtifactReusedOnByteIdenticalProductSource': True, 'kind': 'APPROVED_TEAM_REAL_LOGOUT_AND_STRICT_FULL_CUSTOMER_REGRESSION', 'tests': tests, 'reason': 'effective V2ACK7276824181 + V3ACK7277047024; exact20-title Java CASES alignment; real Team UI logout added underV2 own-cleanup; strict Java0active-session guard unchanged; original420assertions retained in422; Facilities/Team25s/global120s/retry0; no production changes',
            'startedAt': datetime.datetime.now(datetime.timezone.utc).isoformat(),
            'controllerSha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
            'frontendArtifactSha256': digest_tree(work / 'app/frontend/web/dist-customer')}
(private / 'combined-metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
print(json.dumps({'phase': 'START', 'runId': execution, 'sourceSha': source}), flush=True)
flags = subprocess.CREATE_NO_WINDOW
with (private / 'controller.private.log').open('w', encoding='utf-8') as log, (private / 'general-observer.private.log').open('w', encoding='utf-8') as general_log, (private / 'personal-observer.private.log').open('w', encoding='utf-8') as personal_log:
    general = subprocess.Popen([sys.executable, str(tools / 'observe-owned-browser-db.py'), '--private', str(private),
                                '--execution', execution, '--docker', str(docker), '--seconds', '600'],
                               stdout=general_log, stderr=subprocess.STDOUT, env=env, creationflags=flags)
    proc = subprocess.Popen(['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File',
                             str(tools / 'run-selected.ps1'), '-Worktree', str(work), '-PrivateDirectory', str(private),
                             '-Tests', tests], stdout=log, stderr=subprocess.STDOUT, env=env, creationflags=flags)
    observer = None
    deadline = time.monotonic() + 180
    while proc.poll() is None and time.monotonic() < deadline:
        if mode == 'customer':
            break
        if any(private.glob('operations-browser-*/personal-operations-trace.json')):
            observer = subprocess.Popen(['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File',
                                         str(work / 'docs/implementation/v1-team/evidence/hoang-s1/capture-owned-personal.ps1'),
                                         '-RunDirectory', str(private), '-Seconds', '600'],
                                        stdout=personal_log, stderr=subprocess.STDOUT, env=env, creationflags=flags)
            break
        time.sleep(.2)
    code = proc.wait()
    exits = {}
    for name, child in [('general', general), ('personal', observer)]:
        if child:
            try:
                exits[name] = child.wait(timeout=8)
            except subprocess.TimeoutExpired:
                child.terminate()
                exits[name] = child.wait(timeout=5)
        else:
            exits[name] = None
metadata.update({'finishedAt': datetime.datetime.now(datetime.timezone.utc).isoformat(),
                 'sourceUnmodified': git('rev-parse', 'HEAD') == source and not git('status', '--short'),
                 'frontendArtifactUnchanged': metadata['frontendArtifactSha256'] == digest_tree(work / 'app/frontend/web/dist-customer'),
                 'observerExits': exits, 'mavenExit': code})
(private / 'combined-metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
summary_path = private / 'runner-completed.json'
summary = json.loads(summary_path.read_text(encoding='utf-8-sig')) if summary_path.exists() else {'summaryUnavailable': True}
print(json.dumps({'phase': 'COMPLETE', 'runId': execution, 'summary': summary, 'observerExits': exits}), flush=True)
sys.exit(code if code else 0 if exits['general'] == 0 and (mode == 'customer' or exits['personal'] == 0) else 1)
