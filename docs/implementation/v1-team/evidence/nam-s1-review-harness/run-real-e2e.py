"""Owns only one fresh S1 test run and read-only observer; never repairs or prunes resources."""
from pathlib import Path
import datetime
import hashlib
import json
import os
import subprocess
import sys
import uuid
import argparse

parser=argparse.ArgumentParser()
parser.add_argument('--tests',default='IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation+nwsRealHttpsBrowserAndPostgres')
selected=parser.parse_args().tests
assert selected in ('IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation+nwsRealHttpsBrowserAndPostgres','IdentityGrantApplicationTests#biaRealHttpsCustomerApplicationToBusinessStation')

root=Path('D:/TLCN/e-logistic').resolve()
work=root/'.demo/nam-s1-real-e2e'
tools=Path(__file__).resolve().parent
docker=Path(os.environ['LOCALAPPDATA'])/'Programs/DockerDesktop/resources/bin/docker.exe'
execution=str(uuid.uuid4())
private=root/'.demo/nam-s1-real-e2e-evidence'/('run-'+execution)
private.mkdir()
def call(args, **kwargs):return subprocess.run(args,check=True,capture_output=True,**kwargs).stdout
def tree_hash(path):
    dig=hashlib.sha256()
    for f in sorted(path.rglob('*')):
        if f.is_file():dig.update(f.relative_to(path).as_posix().encode()+b'\0'+hashlib.sha256(f.read_bytes()).digest())
    return dig.hexdigest()
source='8db9c621aa5ad0cb4c5cadf796017a811804dd8d'
harness=call(['git','-C',str(work),'rev-parse','HEAD']).decode().strip()
assert not call(['git','-C',str(work),'status','--short']).strip()
changed=call(['git','-C',str(work),'diff','--name-only',source,harness]).decode().splitlines()
allowed55={'app/backend/src/test/java/com/elogistic/backend/workflow/internal/web/AdminCoreBrowserRuntime.java',
 'scripts/ci/classify-failures.py','scripts/ci/test_classify_failures.py',
 'docs/implementation/bia-review-bounded-diagnostics.md','docs/quality/traceability.md'}
assert all(p.startswith('app/frontend/web/runtime-tests/') or p in allowed55 for p in changed),changed
assert not call(['git','-C',str(work),'diff','--name-only',source,harness,'--','app/backend/src/main','app/frontend/web/src','contracts','specs','.github']), 'RUNTIME_DELTA_FORBIDDEN'
host=call([str(docker),'context','inspect','--format','{{.Endpoints.docker.Host}}']).decode().strip()
assert host.startswith('npipe://'), 'LOCAL_DOCKER_REQUIRED'
assert call(['node','--version']).decode().strip()=='v24.13.0'
env=os.environ.copy()
assert not env.get('NODE_OPTIONS'), 'UNTRUSTED_NODE_OPTIONS'
env.update({'DOCKER_HOST':host,'TESTCONTAINERS_HOST_OVERRIDE':'127.0.0.1',
 'TESTCONTAINERS_RYUK_DISABLED':'false','TESTCONTAINERS_RYUK_CONTAINER_PRIVILEGED':'false',
 'TESTCONTAINERS_REUSE_ENABLE':'false','TESTCONTAINERS_CHECKS_DISABLE':'false',
 'TASK_C_EXECUTION_ID':execution,'TASK_C_PRIVATE_DIRECTORY':str(private),
 'S1_REAL_ACCEPTANCE':'true','S1_SOURCE_SHA':source,'S1_FRONTEND_BUILD_SHA':source,
 'S1_BACKEND_BUILD_SHA':source,'S1_TEST_HARNESS_SHA':harness})
env['PATH']=str(docker.parent)+os.pathsep+env['PATH']
meta={'SOURCE_SHA':source,'FRONTEND_BUILD_SHA':source,'BACKEND_BUILD_SHA':source,
 'TEST_HARNESS_SHA':harness,'INSTRUMENTATION_DIFF':changed,
 'FRONTEND_ARTIFACT_SHA256':tree_hash(work/'app/frontend/web/dist-customer'),
 'BACKEND_JAR_SHA256':hashlib.sha256((work/'app/backend/target/backend-0.0.1-SNAPSHOT.jar').read_bytes()).hexdigest(),
 'BACKEND_CLASSES_SHA256':tree_hash(work/'app/backend/target/classes'),
 'TEST_ENVIRONMENT':'OWNED_LOCAL_HTTPS_EDGE_PG18_ISOLATED_FIXTURE',
 'TEST_RUN_ID':execution,'STARTED_AT':datetime.datetime.now(datetime.timezone.utc).isoformat(),
 'node':call(['node','--version']).decode().strip(),
 'scripts':{p.name:hashlib.sha256(p.read_bytes()).hexdigest() for p in tools.glob('*') if p.suffix in ('.py','.ps1','.sql','.java','.mjs')}}
(private/'run-metadata.json').write_text(json.dumps(meta,indent=2)+'\n',encoding='utf-8')
print(json.dumps({'phase':'STARTING_REAL_UI_HTTPS_PG18','runId':execution,'privateDirectory':str(private),'runtimeSource':source,'testHarness':harness}),flush=True)
flags=getattr(subprocess,'CREATE_NO_WINDOW',0)
with (private/'observer.private.log').open('w',encoding='utf-8') as observer_log:
    observer=subprocess.Popen([sys.executable,str(tools/'observe-owned-browser-db.py'),'--private',str(private),'--execution',execution,'--docker',str(docker)],stdout=observer_log,stderr=subprocess.STDOUT,env=env,creationflags=flags)
    tests=selected
    proc=subprocess.run(['powershell.exe','-NoProfile','-ExecutionPolicy','Bypass','-File',str(tools/'run-selected.ps1'),'-Worktree',str(work),'-PrivateDirectory',str(private),'-Tests',tests],env=env,creationflags=flags)
    if not (private/'runner-completed.json').exists():
        (private/'runner-completed.json').write_text(json.dumps({'mavenExit':proc.returncode,'summaryUnavailable':True}),encoding='utf-8')
    try:observer.wait(timeout=8)
    except subprocess.TimeoutExpired:observer.terminate();observer.wait(timeout=5)
meta['FINISHED_AT']=datetime.datetime.now(datetime.timezone.utc).isoformat()
meta['frontendArtifactUnchanged']=meta['FRONTEND_ARTIFACT_SHA256']==tree_hash(work/'app/frontend/web/dist-customer')
meta['backendClassesUnchanged']=meta['BACKEND_CLASSES_SHA256']==tree_hash(work/'app/backend/target/classes')
(private/'run-metadata.json').write_text(json.dumps(meta,indent=2)+'\n',encoding='utf-8')
summary=json.loads((private/'runner-completed.json').read_text(encoding='utf-8-sig'))
print(json.dumps({'phase':'RUN_COMPLETED','runId':execution,'privateDirectory':str(private),'summary':summary,'frontendArtifactUnchanged':meta['frontendArtifactUnchanged'],'backendClassesUnchanged':meta['backendClassesUnchanged']}),flush=True)
raise SystemExit(proc.returncode)
