from pathlib import Path
import hashlib
import json
import subprocess
import xml.etree.ElementTree as ET

root = Path('D:/TLCN/e-logistic')
run_id = 'b3061799-c93b-461b-aa45-5925729a63c3'
private = root / '.demo/nam-s1-real-e2e-evidence' / ('run-' + run_id)
work = root / '.demo/nam-s1-real-e2e'
read = lambda p: json.loads(p.read_text(encoding='utf-8-sig'))
meta = read(private / 'combined-metadata.json')
summary = read(private / 'runner-completed.json')
assert meta['sourceUnmodified'] and meta['observerExits'] == {'general': 0, 'personal': 0} and meta['frontendArtifactUnchanged'] and summary['mavenExit'] == 0
assert summary['passed'] == summary['tests'] == 1
browser = list(private.glob('operations-browser-*'))
assert len(browser) == 1
browser = browser[0]
trace = read(browser / 'personal-operations-trace.json')
before = read(browser / 'personal-pg18-before.json')
after = read(browser / 'personal-pg18-after.json')
assert trace['phase'] == 'CUSTOMER_READBACK_PASS'
for key in ('shipmentId', 'actorId', 'siteId'):
    assert trace[key] == before[key] == after[key]
assert set(trace['parcelIds']) == set(before['parcelIds']) == set(after['parcelIds']) and len(set(trace['parcelIds'])) == 2
assert before['acceptanceCount'] == before['custodyCount'] == before['trackingCount'] == 0
assert (after['acceptanceCount'], after['custodyCount'], after['trackingCount'], after['auditCount']) == (1, 2, 1, 1)
assert trace['actorId'] != after['ownerId']
for key in ('ownerId', 'ownerType', 'organizationId', 'facilityId', 'bookingCarrierState', 'paymentState', 'obligationId', 'amountVnd'):
    assert before[key] == after[key]
assert after['paymentState'] == 'UNPAID' and after['bookingCarrierState'] == 'NOT_ACCEPTED'
assert trace['acceptanceId'] == after['acceptanceId'] == after['receiptTargetId'] == after['acceptance']['id']
assert set(trace['scanIds']) == {s['scanId'] for s in after['scans']} == {s['scanId'] for s in after['custody']}
assert set(trace['parcelIds']) == {s['parcelId'] for s in after['custody']}
assert after['tracking'][0]['eventId'] in trace['eventIds'] and after['tracking'][0]['sourceAcceptanceId'] == trace['acceptanceId']
assert set(after['tracking'][0]['parcelIds']) == set(trace['parcelIds'])
receipt = next(r for r in after['receipts'] if r['operation'] == 'ACCEPT')
command = next(r for r in trace['protocol'] if r['method'] == 'POST' and r['path'].endswith('/acceptance'))
assert command['status'] == 200 and command['key'] == receipt['operationKey']
audit = next(a for a in after['audits'] if a['operation'] == 'ACCEPT')
assert audit['requestId'] == after['acceptance']['requestId'] and audit['targetId'] == trace['acceptanceId']
xml = ET.parse(private / 'TEST-com.elogistic.backend.identity.internal.infrastructure.IdentityGrantApplicationTests.xml')
classpath = next(p.attrib['value'] for p in xml.findall('./properties/property') if p.attrib['name'] == 'java.class.path')
parts = [p for p in classpath.split(';') if any(x in p.replace('\\', '/') for x in ('/pdfbox/', '/fontbox/', '/pdfbox-io/', '/zxing/', '/commons-logging/'))]
assert len(parts) >= 5
classpath = ';'.join(parts)
classes = private / 'consumer-label-classes'
classes.mkdir()
verifier = work / 'docs/implementation/v1-team/evidence/hoang-s1/VerifyPersonalStationLabel.java'
subprocess.run(['javac', '-cp', classpath, '-d', str(classes), str(verifier)], check=True, capture_output=True)
result = subprocess.run(['java', '-cp', str(classes) + ';' + classpath, 'VerifyPersonalStationLabel',
                         str(browser / 'personal-operations-labels.pdf'), 'AP-SIM-' + trace['shipmentId'].replace('-', ''),
                         *['AP-P-' + p.replace('-', '') for p in trace['parcelIds']]],
                        check=True, capture_output=True, text=True)
pdf = json.loads(result.stdout.strip())
assert pdf['status'] == 'PASS' and pdf['sha256'] == trace['labelSha256']
assert (private / 'task-c-runtime.d/identity-grants.stopped').is_file()
evidence = {'format': 'NAM_INDEPENDENT_PERSONAL_OPS_CONSUMER_1', 'sourceSha': meta['sourceSha'],
            'runId': run_id, 'metadata': meta, 'summary': summary,
            'browser': read(browser / 'safe-browser-results.json'),
            'trace': trace, 'postgresBefore': before, 'postgresAfter': after,
            'independentPdf': pdf, 'cleanup': 'OWNED_STOPPED',
            'uiNegativeReview': 'PR61_F01_CLOSED_17_PASS_AND_COMBINED_PROVIDER_16_PASS',
            'acceptanceLimit': 'Fresh Personal dedicated OPS + reviewed History provider candidate PASS; not actual develop integration or G7 acceptance',
            'screenshots': [{'file': p.name, 'sha256': hashlib.sha256(p.read_bytes()).hexdigest()}
                            for p in sorted(browser.glob('*.png'))]}
output = root / '.demo/t1-nam-20261129/s1-final-ux/current-personal-proof.json'
output.write_text(json.dumps(evidence, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'runId': run_id, 'source': meta['sourceSha'], 'shipmentId': trace['shipmentId'],
                  'junit': '1/1 PASS', 'pdf': pdf, 'sameRunBindings': 'PASS', 'cleanup': 'OWNED_STOPPED'}))
