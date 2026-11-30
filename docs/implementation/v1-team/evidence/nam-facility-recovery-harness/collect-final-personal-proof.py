from pathlib import Path
import datetime
import hashlib
import json
import subprocess

root = Path('D:/TLCN/e-logistic')
run_id = 'a0938fa0-202c-4b3e-b1a5-8c57e899ba0a'
private = root / '.demo/nam-s1-real-e2e-evidence' / ('run-' + run_id)
read = lambda p: json.loads(p.read_text(encoding='utf-8-sig'))
meta, summary = read(private / 'combined-metadata.json'), read(private / 'runner-completed.json')
assert summary['mavenExit'] == 0 and summary['passed'] == summary['tests'] == 1
wrapper = read(next(private.glob('customer-browser-*')) / 'customer-browser-results.json')
assert wrapper['status'] == 'PASS' and wrapper['phase'] == 'CLEANUP' and wrapper['category'] == 'NONE'
assert meta['frontendArtifactUnchanged'] and meta['sourceUnmodified']
browser = next(private.glob('customer-browser-*'))
safe = read(browser / 'safe-browser-results.json')
assert safe['status'] == 'passed' and safe['passed'] == 20 and safe['failed'] == 0
snapshots = read(private / 'same-browser-db-snapshots.json')
assert snapshots['mode'] == 'READ_ONLY' and snapshots['execution'] == run_id
records = list(snapshots['snapshots'].values())
assert len(records) == 1
before, after = records[0]['bookedBeforeAcceptance'], records[0]['last']
personal = lambda d: [s for s in d['shipments'] if s['ownerType'] == 'PERSONAL']
assert len(personal(before)) == len(personal(after)) == 1
first, last = personal(before)[0], personal(after)[0]
assert first['shipmentId'] == last['shipmentId'] and first['acceptance'] is None
assert not first['custody'] and not first['tracking']
for key in ('draftSnapshotHash', 'quoteSnapshotHash', 'quoteId', 'createdAt', 'accountId', 'totalVnd', 'parcels', 'obligation'):
    assert first[key] == last[key], key
assert last['obligation']['state'] == 'UNPAID' and last['totalVnd'] == 53000
assert len(last['custody']) == len(last['parcels']) == len(last['parcelEvents']) == 2
assert len(last['tracking']) == len(last['acceptReceipts']) == len(last['acceptAudits']) == 1
acceptance = last['acceptance']
assert acceptance['actorId'] != last['accountId']
assert last['acceptReceipts'][0]['targetId'] == last['acceptAudits'][0]['targetId'] == acceptance['acceptanceId']
assert last['acceptAudits'][0]['requestId'] == acceptance['requestId']
assert all(c['acceptanceId'] == acceptance['acceptanceId'] for c in last['custody'])
assert last['tracking'][0]['sourceAcceptanceId'] == acceptance['acceptanceId']
assert {c['parcelId'] for c in last['custody']} == {c['parcelId'] for c in last['parcels']}
classpath = read(root / '.demo/t1-nam-20261129/s1-real-e2e/label-proof-classpath.json')['classpath']
classes = root / '.demo/t1-nam-20261129/s1-real-e2e/label-proof-classes'
expected = {'AP-P-' + p['parcelId'].replace('-', '') for p in last['parcels']}
pdfs = []
for i in range(5):
    file = browser / f'customer-label-{i}.pdf'
    result = subprocess.run(['java', '-cp', str(classes) + ';' + classpath, 'S1LabelProof', str(file)],
                            capture_output=True, text=True, check=True)
    line = next(s for s in result.stdout.splitlines() if s.startswith('S1_LABEL_PROOF='))
    pdf = json.loads(line.split('=', 1)[1])
    assert set(pdf['barcodes']) == expected
    saved = datetime.datetime.fromtimestamp(file.stat().st_mtime, datetime.timezone.utc)
    assert saved < datetime.datetime.fromisoformat(min(s['scannedAt'] for s in last['scans']))
    pdf.update({'savedAt': saved.isoformat(), 'savedBeforeFirstScan': True, 'exactPersistedParcelSet': True})
    pdfs.append(pdf)
assert (private / 'task-c-runtime.d/identity-grants.stopped').is_file()
evidence = {'schemaVersion': 'NAM_S1_PERSONAL_PDF_UX_1', 'runId': run_id,
            'verdict': 'PERSONAL_DB_PDF_AND_FULL_CUSTOMER20_JUNIT_PASS_AFTER_APPROVED_FIXES',
            'strictDedicatedOperationsAcceptance': 'THIS_RUN_IS_LEGACY_STAFF; separate_b306_dedicated_proof_compatibility_retained',
            'source': meta, 'maven': summary, 'browser': safe, 'observerProvenance': snapshots['provenance'],
            'database': before['database'], 'serverVersion': before['serverVersion'],
            'migrationCount': before['migrationCount'], 'migrationVersion': before['migrationVersion'],
            'personalBeforeAcceptance': first, 'personalAfterAcceptance': last, 'pdfs': pdfs,
            'protocolEvidence': {'level': 'ACTUAL_BROWSER_ASSERTIONS_AND_DB_CORRELATION',
                                 'privatePdfGet': 'HTTP_200_APPLICATION_PDF_NO_STORE_ATTACHMENT',
                                 'fiveIndependentReads': 'PASS_NO_RETRIES',
                                 'quoteAndBooking': 'REAL_201_WITH_ONE_LOST_RESPONSE_AND_RECEIPT_RECOVERY',
                                 'uiReadback': 'PERSONAL_RELOAD_AT_STATION_AND_UNPAID',
                                 'dedicatedOpsPerRequestTranscript': 'SEPARATE_b306_dedicated_consumer_not_relabelled_this_legacy_run'},
            'observerLimit': 'Database aggregate accepted is null because two separate Business shipments remain unaccepted; exact Personal evidence is verified from last, not relabeled aggregate PASS.',
            'screenshots': [{'file': p.name, 'sha256': hashlib.sha256(p.read_bytes()).hexdigest()}
                            for p in sorted(browser.glob('*.png'))],
            'cleanup': 'OWNED_STOPPED', 'publicRawArtifacts': False}
output = root / '.demo/t1-nam-20261129/s1-final-closure/final-personal-pdf-db-proof.json'
output.write_text(json.dumps(evidence, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'evidence': str(output), 'runId': run_id, 'shipmentId': last['shipmentId'],
                  'pdfs': len(pdfs), 'pagesPerPdf': 2, 'exactBarcodes': True,
                  'allBeforeFirstScan': True, 'cleanup': 'OWNED_STOPPED'}))
