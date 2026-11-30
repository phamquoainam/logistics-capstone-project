"""One independent consumer run of Hoang's unmodified dedicated Personal source."""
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
work = root / '.demo/nam-review-pr61'
tools = root / '.demo/t1-nam-20261129/s1-real-e2e'
execution = str(uuid.uuid4())
private = root / '.demo/nam-s1-real-e2e-evidence' / ('run-' + execution)
source = '7622c1f7c54d695a9dce6a5e58b4fd698244ba33'
git = lambda *args: subprocess.check_output(['git', '-C', str(work), *args]).decode().strip()
assert git('rev-parse', 'HEAD') == source and not git('status', '--short')
assert not git('diff', '--name-only', '8db9c62', source, '--', 'app/backend', 'contracts', '.github', 'specs')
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
            'TASK_C_PRIVATE_DIRECTORY': str(private), 'V1B_CAPTURE_OWNED_PG18': '1'})
metadata = {'execution': execution, 'sourceSha': source, 'producerRuntimeSha': '26be7885503cf1a1cbea24042a6f4e37084437a0',
            'kind': 'INDEPENDENT_NAM_DEDICATED_PERSONAL_CONSUMER', 'sourceUnmodified': True,
            'startedAt': datetime.datetime.now(datetime.timezone.utc).isoformat(),
            'controllerSha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest()}
(private / 'consumer-metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
print(json.dumps({'phase': 'START', 'runId': execution, 'sourceSha': source}), flush=True)
flags = subprocess.CREATE_NO_WINDOW
observer = None
with (private / 'controller.private.log').open('w', encoding='utf-8') as main_log, (private / 'producer-observer.private.log').open('w', encoding='utf-8') as observer_log:
    proc = subprocess.Popen(['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File',
                             str(tools / 'run-selected.ps1'), '-Worktree', str(work),
                             '-PrivateDirectory', str(private), '-Tests',
                             'IdentityGrantApplicationTests#nwsRealHttpsBrowserAndPostgres'],
                            stdout=main_log, stderr=subprocess.STDOUT, env=env, creationflags=flags)
    deadline = time.monotonic() + 180
    while proc.poll() is None and time.monotonic() < deadline:
        if (private / 'task-c-runtime.txt').is_file():
            observer = subprocess.Popen(['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File',
                                         str(work / 'docs/implementation/v1-team/evidence/hoang-s1/capture-owned-personal.ps1'),
                                         '-RunDirectory', str(private), '-Seconds', '300'],
                                        stdout=observer_log, stderr=subprocess.STDOUT, env=env, creationflags=flags)
            break
        time.sleep(.2)
    code = proc.wait()
    if observer:
        try:
            observer_code = observer.wait(timeout=8)
        except subprocess.TimeoutExpired:
            observer.terminate()
            observer_code = observer.wait(timeout=5)
    else:
        observer_code = None
metadata.update({'finishedAt': datetime.datetime.now(datetime.timezone.utc).isoformat(),
                 'sourceUnmodified': git('rev-parse', 'HEAD') == source and not git('status', '--short'),
                 'observerExit': observer_code, 'mavenExit': code})
(private / 'consumer-metadata.json').write_text(json.dumps(metadata, indent=2), encoding='utf-8')
summary_path = private / 'runner-completed.json'
summary = json.loads(summary_path.read_text(encoding='utf-8-sig')) if summary_path.exists() else {'summaryUnavailable': True}
print(json.dumps({'phase': 'COMPLETE', 'runId': execution, 'summary': summary, 'observerExit': observer_code}), flush=True)
sys.exit(code if code else 0 if observer_code == 0 else 1)
