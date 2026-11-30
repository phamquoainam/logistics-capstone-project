"""One existing Customer browser regression; read-only observer, no fixture edits."""
from pathlib import Path
import datetime
import hashlib
import json
import os
import subprocess
import sys
import uuid

root = Path('D:/TLCN/e-logistic')
work = root / '.demo/nam-s1-customer-ux'
scripts = Path(__file__).resolve().parent
execution = str(uuid.uuid4())
private = root / '.demo/nam-s1-real-e2e-evidence' / ('run-' + execution)

def call(args):
    return subprocess.run(args, check=True, capture_output=True).stdout.decode().strip()

def digest_tree(path):
    result = hashlib.sha256()
    for p in sorted(path.rglob('*')):
        if p.is_file():
            result.update(p.relative_to(path).as_posix().encode() + b'\0' + hashlib.sha256(p.read_bytes()).digest())
    return result.hexdigest()

baseline = '8db9c621aa5ad0cb4c5cadf796017a811804dd8d'
source = call(['git', '-C', str(work), 'rev-parse', 'HEAD'])
assert not call(['git', '-C', str(work), 'status', '--short'])
assert not call(['git', '-C', str(work), 'diff', '--name-only', baseline, source, '--',
                 'app/backend', 'contracts', 'specs', '.github',
                 'app/frontend/web/runtime-tests/operations-entry.spec.ts'])
private.mkdir()
docker = Path(os.environ['LOCALAPPDATA']) / 'Programs/DockerDesktop/resources/bin/docker.exe'
host = call([str(docker), 'context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'])
assert host.startswith('npipe://')
env = os.environ.copy()
assert not env.get('NODE_OPTIONS')
env.update({'PATH': str(docker.parent) + os.pathsep + env['PATH'], 'DOCKER_HOST': host,
            'TESTCONTAINERS_HOST_OVERRIDE': '127.0.0.1', 'TESTCONTAINERS_RYUK_DISABLED': 'false',
            'TESTCONTAINERS_RYUK_CONTAINER_PRIVILEGED': 'false', 'TESTCONTAINERS_REUSE_ENABLE': 'false',
            'TESTCONTAINERS_CHECKS_DISABLE': 'false', 'TASK_C_EXECUTION_ID': execution,
            'TASK_C_PRIVATE_DIRECTORY': str(private)})
metadata = {'sourceSha': source, 'backendSourceSha': baseline, 'frontendBuildSha': source,
            'testHarnessSha': source, 'execution': execution, 'mode': 'EXISTING_CUSTOMER_REGRESSION',
            'startedAt': datetime.datetime.now(datetime.timezone.utc).isoformat(),
            'frontendArtifactSha256': digest_tree(work / 'app/frontend/web/dist-customer'),
            'tests': 'IdentityGrantApplicationTests#customerEntryBrowserUsesActualHttpsPostgresAndSmtp'}
(private / 'run-metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
print(json.dumps({'phase': 'START', 'execution': execution, 'sourceSha': source}), flush=True)
with (private / 'observer.private.log').open('w', encoding='utf-8') as log:
    observer = subprocess.Popen([sys.executable, str(scripts / 'observe-owned-browser-db.py'),
                                 '--private', str(private), '--execution', execution,
                                 '--docker', str(docker)], stdout=log, stderr=subprocess.STDOUT,
                                env=env, creationflags=subprocess.CREATE_NO_WINDOW)
    result = subprocess.run(['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File',
                             str(scripts / 'run-selected.ps1'), '-Worktree', str(work),
                             '-PrivateDirectory', str(private), '-Tests', metadata['tests']],
                            env=env, creationflags=subprocess.CREATE_NO_WINDOW)
    if not (private / 'runner-completed.json').exists():
        (private / 'runner-completed.json').write_text(json.dumps({'mavenExit': result.returncode,
                                                                  'summaryUnavailable': True}))
    try:
        observer.wait(timeout=8)
    except subprocess.TimeoutExpired:
        observer.terminate()
        observer.wait(timeout=5)
metadata.update({'finishedAt': datetime.datetime.now(datetime.timezone.utc).isoformat(),
                 'frontendArtifactUnchanged': metadata['frontendArtifactSha256'] == digest_tree(work / 'app/frontend/web/dist-customer'),
                 'sourceUnchanged': source == call(['git', '-C', str(work), 'rev-parse', 'HEAD']) and not call(['git', '-C', str(work), 'status', '--short'])})
(private / 'run-metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
print(json.dumps({'phase': 'COMPLETE', 'execution': execution, 'summary':
                  json.loads((private / 'runner-completed.json').read_text(encoding='utf-8-sig'))}), flush=True)
sys.exit(result.returncode)
