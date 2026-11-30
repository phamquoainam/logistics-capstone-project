"""Finite, read-only observation of this run's exact owned PG18; never supplies business facts."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time

p = argparse.ArgumentParser()
p.add_argument('--private', required=True)
p.add_argument('--execution', required=True)
p.add_argument('--docker', required=True)
p.add_argument('--seconds', type=int, default=420)
a = p.parse_args()
directory = Path(a.private).resolve()
assert directory.is_dir() and re.fullmatch(r'[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}', a.execution)
sql = Path(__file__).with_name('browser-db-observer.sql').read_text(encoding='utf-8')
assert sql.startswith('BEGIN READ ONLY;') and sql.rstrip().endswith('COMMIT;')
output = directory / 'same-browser-db-snapshots.json'
snapshots = {}
current = {}
completed = set()
failures = set()
timings = {'cycles': 0, 'maxCycleSeconds': 0, 'checkpointFilesSeen': 0}
provenance = None
started = time.monotonic()


def run(args, stdin=None):
    result = subprocess.run([a.docker, *args], input=stdin, capture_output=True, text=True, timeout=5)
    if result.returncode:
        raise RuntimeError('OWNED_OBSERVATION_UNAVAILABLE')
    return result.stdout.strip()


def save():
    output.write_text(json.dumps({'execution': a.execution, 'mode': 'READ_ONLY',
        'provenance': provenance, 'snapshots': snapshots, 'observationCategories': sorted(failures), 'timings': timings}, indent=2) + '\n', encoding='utf-8')


def acknowledge_browser_checkpoints():
    for trace in directory.glob('*browser*/s1-real-*-ui.json'):
        timings['checkpointFilesSeen'] += 1
        try:
            data = json.loads(trace.read_text(encoding='utf-8'))
            audience = data['audience']
            assert audience in ('PERSONAL', 'BUSINESS')
            ack_path = trace.with_name('s1-real-' + audience.lower() + '-db-observed.json')
            ack = json.loads(ack_path.read_text(encoding='utf-8')) if ack_path.exists() else {'audience': audience, 'execution': a.execution, 'checkpoints': []}
            for checkpoint in data.get('checkpoints', []):
                if any(x['sequence'] == checkpoint['sequence'] for x in ack['checkpoints']):
                    continue
                expected = checkpoint['data']
                for db, captured in current.items():
                    quote = next((q for q in captured.get('quotes', []) if q['quoteId'] == expected.get('quoteId')), None)
                    ship = next((s for s in captured['shipments'] if s['shipmentId'] == expected.get('shipmentId')), None)
                    phase = checkpoint['phase']
                    matched = phase == 'QUOTE_READY' and quote is not None and quote['consumedBy'] is None and not any(s['quoteId'] == quote['quoteId'] for s in captured['shipments'])
                    if ship and phase in ('BOOKED_WAITING', 'ACCEPTED', 'UI_READBACK'):
                        exact = {p['parcelId'] for p in ship['parcels']} == set(expected['parcelIds']) and len(ship['parcels']) == 2 and ship['ownerType'] == audience
                        if phase == 'BOOKED_WAITING':
                            matched = exact and ship['acceptance'] is None and not ship['tracking'] and not ship['custody'] and ship['obligation']['state'] == 'UNPAID'
                        else:
                            matched = exact and ship['acceptance'] is not None and len(ship['custody']) == 2 and len(ship['tracking']) == 1 and len(ship['parcelEvents']) == 2 and len(ship['acceptReceipts']) == len(ship['acceptAudits']) == 1
                            if phase == 'ACCEPTED':
                                matched = matched and ship['acceptReceipts'][0]['operationKey'] == expected['operationKey']
                            else:
                                matched = matched and set(expected['trackingEventIds']) == {e['eventId'] for e in ship['tracking']} and expected['handlingState'] == 'AT_STATION'
                    if not matched:
                        continue
                    states = snapshots[db]
                    states.setdefault('browserCheckpoints', []).append({'sequence': checkpoint['sequence'], 'phase': phase, 'browserTrace': trace.name, 'captured': captured})
                    ack['checkpoints'].append({'sequence': checkpoint['sequence'], 'phase': phase, 'database': db, 'snapshot': captured})
                    ack_path.write_text(json.dumps(ack, indent=2) + '\n', encoding='utf-8')
                    save()
                    break
        except (OSError, json.JSONDecodeError):
            continue


while time.monotonic() - started < a.seconds:
    cycle_start = time.monotonic()
    if (directory / 'runner-completed.json').exists():
        break
    lifecycle = directory / 'task-c-runtime.d' / 'identity-grants.created'
    if not lifecycle.exists():
        time.sleep(.15)
        continue
    try:
        facts = dict(line.split('=', 1) for line in lifecycle.read_text(encoding='ascii').splitlines() if '=' in line)
        assert facts['execution'] == 'local:' + a.execution
        cid = facts['pgContainer']
        assert re.fullmatch('[a-f0-9]{64}', cid)
        labels = json.loads(run(['inspect', '--format', '{{json .Config.Labels}}', cid]))
        assert labels['com.elogistic.task-c.run'] == facts['pgLabelRun'] == facts['taskRun']
        assert labels['org.testcontainers.sessionId'] == facts['pgLabelSession'] == facts['session']
        assert facts['pgImage'].startswith('postgres:18.6-bookworm@sha256:')
        provenance = {k: facts[k] for k in ('execution', 'taskRun', 'session', 'pgContainer', 'pgImage')}
        base = ['exec', '-i', cid, 'psql', '--no-password', '-X', '-qAt', '-v', 'ON_ERROR_STOP=1', '-U', 'task_c_bootstrap']
        # Business browser uses IsolatedAdminTestDatabase inside this same owned container,
        # with the exact parent's canonical owner, rather than the parent task_c database.
        databases = run([*base, '-d', 'postgres'], "BEGIN READ ONLY; SELECT d.datname FROM pg_database d JOIN pg_roles r ON r.oid=d.datdba WHERE r.rolname ~ '^owner_[a-f0-9]{32}$' AND EXISTS(SELECT 1 FROM pg_database p WHERE p.datname='task_c_'||substring(r.rolname from 7) AND p.datdba=d.datdba) AND (d.datname='task_c_'||substring(r.rolname from 7) OR d.datname ~ '^argopost_admin_uat_[a-f0-9]{12}$'); COMMIT;").splitlines()
        for db in databases:
            if db in completed:
                continue
            assert re.fullmatch('(?:task_c_[a-f0-9]{32}|argopost_admin_uat_[a-f0-9]{12})', db)
            try:
                captured = json.loads(run([*base, '-d', db], sql))
            except (RuntimeError, json.JSONDecodeError, subprocess.TimeoutExpired):
                failures.add('SCHEMA_OR_LIFECYCLE_NOT_READY')
                continue
            current[db] = captured
            states = snapshots.setdefault(db, {'first': captured, 'bookedBeforeAcceptance': None, 'accepted': None})
            states['last'] = captured
            if captured['shipments']:
                if all(s['acceptance'] is None for s in captured['shipments']):
                    states['bookedBeforeAcceptance'] = captured
                elif all(s['acceptance'] and len(s['custody']) == 2 and len(s['tracking']) == 1
                         and len(s['parcelEvents']) == 2 and len(s['acceptReceipts']) == 1
                         and len(s['acceptAudits']) == 1 for s in captured['shipments']):
                    states['accepted'] = captured
                    completed.add(db)
            save()
        acknowledge_browser_checkpoints()
    except (AssertionError, KeyError):
        failures.add('OWNERSHIP_PROOF_REJECTED')
        save()
        break
    except (RuntimeError, json.JSONDecodeError, subprocess.TimeoutExpired, OSError):
        failures.add('LIFECYCLE_TRANSITION')
    timings['cycles'] += 1
    timings['maxCycleSeconds'] = max(timings['maxCycleSeconds'], round(time.monotonic() - cycle_start, 3))
    time.sleep(.15)

save()
print(json.dumps({'observer': 'COMPLETE', 'readOnly': True, 'ownedDatabasesObserved': len(snapshots),
                  'acceptedBrowserDatabasesCaptured': len(completed), 'output': str(output)}))
