from pathlib import Path
import datetime
import json
import subprocess

root = Path('D:/TLCN/e-logistic')
run_id = '82e5ee02-c966-4152-9320-405f574b344b'
private = root / '.demo/nam-s1-real-e2e-evidence' / ('run-' + run_id)
read = lambda p: json.loads(p.read_text(encoding='utf-8-sig'))
meta = read(private / 'combined-metadata.json')
summary = read(private / 'runner-completed.json')
assert meta['sourceUnmodified'] and meta['frontendArtifactUnchanged']
assert next(c for c in summary['cases'] if c['test'] == 'biaRealHttpsCustomerApplicationToBusinessStation')['status'] == 'PASS'
browser = next(private.glob('admin-core-browser-*'))
safe = read(browser / 'safe-browser-results.json')
assert safe['status'] == 'passed' and safe['passed'] == 1
ui = read(browser / 's1-real-business-ui.json')
assert ui['status'] == 'BROWSER_JOURNEY_COMPLETE' and ui['sourceSha'] == meta['sourceSha']
db = read(private / 'same-browser-db-snapshots.json')
assert db['execution'] == run_id and db['mode'] == 'READ_ONLY'
group = next(v for k, v in db['snapshots'].items() if k.startswith('argopost_admin_uat_'))
checkpoints = group['browserCheckpoints']
assert [(c['sequence'], c['phase']) for c in checkpoints] == [(1, 'QUOTE_READY'), (2, 'BOOKED_WAITING'), (3, 'ACCEPTED'), (4, 'UI_READBACK')]
before = group['bookedBeforeAcceptance']['shipments'][0]
after = group['accepted']['shipments'][0]
last = group['last']['shipments'][0]
assert before['acceptance'] is None and not before['custody'] and not before['tracking']
for key in ('shipmentId', 'ownerType', 'organizationId', 'facilityId', 'quoteId', 'createdAt', 'totalVnd', 'draftSnapshotHash', 'quoteSnapshotHash', 'parcels', 'obligation', 'organizationBookingReceipts'):
    assert before[key] == after[key] == last[key], key
assert after['ownerType'] == 'BUSINESS' and after['bookingState'] == 'CONFIRMED' and after['carrierState'] == 'NOT_ACCEPTED'
assert after['obligation']['state'] == 'UNPAID' and after['totalVnd'] == 50000
assert len(after['scans']) == len(after['custody']) == len(after['parcels']) == len(after['parcelEvents']) == 2
assert len(after['tracking']) == len(after['acceptReceipts']) == len(after['acceptAudits']) == 1
acceptance = after['acceptance']
assert acceptance['actorId'] != after['organizationBookingReceipts'][0]['actorId']
assert after['acceptReceipts'][0]['targetId'] == after['acceptAudits'][0]['targetId'] == acceptance['acceptanceId']
assert after['acceptAudits'][0]['requestId'] == acceptance['requestId']
assert after['tracking'][0]['sourceAcceptanceId'] == acceptance['acceptanceId']
assert {x['parcelId'] for x in after['parcels']} == {x['parcelId'] for x in after['custody']} == {x['parcelId'] for x in after['parcelEvents']}
assert {x['scanId'] for x in after['scans']} == {x['scanId'] for x in after['custody']}
assert all(x['acceptanceId'] == acceptance['acceptanceId'] and x['actorId'] == acceptance['actorId'] for x in after['custody'])
commands = [h for h in ui['http'] if h['method'] == 'POST' and h['path'].endswith('/acceptance')]
assert len(commands) == 1 and commands[0]['status'] == 200 and commands[0]['operationKey'] == after['acceptReceipts'][0]['operationKey']
receipt = next(s for s in ui['steps'] if s['name'] == 'RECEIPT_READ')['facts']
assert receipt['targetId'] == acceptance['acceptanceId'] and receipt['shipmentId'] == after['shipmentId'] and receipt['outcome'] == 'COMMITTED'
assert next(s for s in ui['steps'] if s['name'] == 'STATION_UI_ACCEPTED')['route'] == '/ops/station'
assert ui['steps'][-1]['route'].endswith('/shipments/' + after['shipmentId'])
tools = root / '.demo/t1-nam-20261129/s1-real-e2e'
classpath = read(tools / 'label-proof-classpath.json')['classpath']
pdf_file = browser / 'bia-labels.pdf'
result = subprocess.run(['java', '-cp', str(tools / 'label-proof-classes') + ';' + classpath, 'S1LabelProof', str(pdf_file)], check=True, capture_output=True, text=True)
pdf = json.loads(next(s for s in result.stdout.splitlines() if s.startswith('S1_LABEL_PROOF=')).split('=', 1)[1])
assert set(pdf['barcodes']) == {'AP-P-' + x['parcelId'].replace('-', '') for x in after['parcels']}
assert datetime.datetime.fromtimestamp(pdf_file.stat().st_mtime, datetime.timezone.utc) < datetime.datetime.fromisoformat(min(s['scannedAt'] for s in after['scans']))
assert (private / 'task-c-runtime.d/identity-grants.stopped').is_file()
evidence = {'runId': run_id, 'source': meta, 'businessBrowser': safe, 'businessBeforeAcceptance': before,
            'businessAfterAcceptance': after, 'browserCheckpointBindings': checkpoints, 'pdf': pdf,
            'genuineDedicatedOpsAndTrackingReadback': True, 'onePhysicalAcceptance': True,
            'immutableBookingAndUnpaid': True, 'pdfBeforeFirstScan': True, 'cleanup': 'OWNED_STOPPED',
            'overallAttempt': summary, 'limit': 'Business case PASS on combined candidate; unrelated failures in the same attempt remain FAIL. Not integrated develop/G7 acceptance. Positive facility remains null.'}
(root / '.demo/t1-nam-20261129/s1-final-ux/current-business-proof.json').write_text(json.dumps(evidence, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'runId': run_id, 'sourceSha': meta['sourceSha'], 'business': 'PASS', 'shipmentId': after['shipmentId'], 'sameRunBindings': 'PASS', 'pdfPages': pdf['pages'], 'exactBarcodes': True, 'cleanup': 'OWNED_STOPPED'}))
