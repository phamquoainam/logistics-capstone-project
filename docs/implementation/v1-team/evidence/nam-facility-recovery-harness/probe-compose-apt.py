import hashlib
import json
from pathlib import Path
import subprocess
import time
import uuid

root = Path('D:/TLCN/e-logistic')
out = root / '.demo/t1-nam-20261129/s1-final-closure'
work = root / '.demo/nam-s1-compose-apt-https'
docker = r'C:\Users\HOAI NAM\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe'
base = '4480ec7b9d8530b63b687c56e80b04a2e67bf942'
path = 'infra/local/Dockerfile.backend'
old = subprocess.check_output(['git', '-C', str(work), 'show', f'{base}:{path}'], text=True)
new = (work / path).read_text(encoding='utf-8')
prefix = "sed -i -e 's|^URIs: http://archive.ubuntu.com/ubuntu/$|URIs: https://archive.ubuntu.com/ubuntu/|' -e 's|^URIs: http://security.ubuntu.com/ubuntu/$|URIs: https://security.ubuntu.com/ubuntu/|' /etc/apt/sources.list.d/ubuntu.sources && "
assert new.replace('RUN ' + prefix, 'RUN ', 1) == old
assert subprocess.check_output(['git', '-C', str(work), 'diff', '--name-only'], text=True).splitlines() == [path]
run = next(x[4:] for x in new.splitlines() if x.startswith('RUN sed -i'))
image = next(x.split()[1] for x in new.splitlines() if x.startswith('FROM '))
name = 'nam-s1-apt-' + uuid.uuid4().hex[:12]
label = 'argopost.task=nam-s1-apt-https-20261130'
prep, install = run.split(' && apt-get update', 1)
# Verify the complete sources file, including suites/components/Signed-By,
# before executing the unchanged package/update/install/cleanup sequence.
script = "set -eu; cp /etc/apt/sources.list.d/ubuntu.sources /tmp/original.sources; " + prep + "; sed -e 's|^URIs: http://archive.ubuntu.com/ubuntu/$|URIs: https://archive.ubuntu.com/ubuntu/|' -e 's|^URIs: http://security.ubuntu.com/ubuntu/$|URIs: https://security.ubuntu.com/ubuntu/|' /tmp/original.sources > /tmp/expected.sources; cmp /tmp/expected.sources /etc/apt/sources.list.d/ubuntu.sources; test -s /etc/ssl/certs/ca-certificates.crt; echo EXACT_SOURCE_CONFIGURATION_PASS; apt-get update" + install + "; psql --version; id argopost; echo EXACT_APT_INSTALL_PASS"
started = time.time()
result = {'authority': 7279631440, 'base': base, 'image': image, 'container': name, 'sourceDiff': 'ONLY_TWO_ANCHORED_URI_SUBSTITUTIONS', 'tlsAndSignatureBypass': False, 'samePackageFlagsAndUser': True}
log = out / 'compose-apt-probe.private.log'
try:
    with log.open('w', encoding='utf-8') as stream:
        p = subprocess.run([docker, 'run', '--rm', '--name', name, '--label', label, '--security-opt', 'no-new-privileges', '--entrypoint', 'sh', image, '-c', script], stdout=stream, stderr=subprocess.STDOUT, timeout=180)
    result['exitCode'] = p.returncode
except subprocess.TimeoutExpired:
    result['exitCode'] = 'CONTROLLER_180S_LIMIT'
finally:
    state = subprocess.run([docker, 'inspect', '--format', '{{ index .Config.Labels "argopost.task" }}', name], capture_output=True, text=True)
    if state.returncode == 0:
        assert state.stdout.strip() == label.split('=', 1)[1]
        subprocess.run([docker, 'rm', '-f', name], capture_output=True, check=True)
    remaining = subprocess.run([docker, 'ps', '-aq', '--filter', 'name=^/' + name + '$', '--filter', 'label=' + label], capture_output=True, text=True, check=True)
    assert not remaining.stdout.strip()
    text = log.read_text(encoding='utf-8')
    result.update({'elapsedSeconds': round(time.time()-started, 3), 'configurationPass': 'EXACT_SOURCE_CONFIGURATION_PASS' in text, 'aptInstallPass': 'EXACT_APT_INSTALL_PASS' in text, 'ownedContainersRemaining': 0, 'privateLogSha256': hashlib.sha256(log.read_bytes()).hexdigest(), 'classification': 'PASS' if 'EXACT_APT_INSTALL_PASS' in text else 'LOCAL_NETWORK_OR_DEPENDENCY_PROBE_FAILED_NOT_HOSTED_PROOF'})
    (out / 'compose-apt-probe-result.json').write_text(json.dumps(result, indent=2)+'\n', encoding='utf-8')
    print(json.dumps(result, indent=2))
