import { test, expect } from '@playwright/test';
import { eligibilityFixture, site, second, shipment } from './fixtures/destination-delivery-eligibility';
import { checkedPair, checkCommand, exactHttps, recordOnce, requireOpsSubject } from '../runtime-tests/support/e-assignment';
import { readFileSync, existsSync } from 'node:fs';
import { checkPendingRelease, releaseStep, type ERelease } from '../runtime-tests/support/e-assignment';
import type { ReleaseWorkspace } from '../src/customer/station-delivery-release';
import { operationsClient } from '../src/customer/operations-client';

const page = eligibilityFixture();
const first = page.items[0];
page.items.push({ ...first, parcelId: second, barcode: 'AP-P-' + second.replaceAll('-', ''), custodyVersion: 7 });
page.totalHeld = 2;
const labels = page.items.map(({ parcelId, shipmentId, barcode, custodyVersion }) =>
  ({ parcelId, shipmentId, barcode, custodyVersion }));
const courier = '40000000-0000-4000-8000-000000000001';
const key = '50000000-0000-4000-8000-000000000001';
test('E observes only the default assignment page requested by the Operations client after reload', async () => {
  const origin = 'https://127.0.0.1:41001';
  const path = '/api/v1/ops/sites/' + site + '/delivery-assignments';
  const code = 'TEST-DEST';
  const original = globalThis.fetch;
  const locks = Object.getOwnPropertyDescriptor(navigator, 'locks');
  const calls: string[] = [];
  try {
    Object.defineProperty(navigator, 'locks', {configurable: true, value: {
      request: (_name: string, work: () => Promise<unknown>) => work()
    }});
    globalThis.fetch = async (url, init) => {
      const target = String(url);
      calls.push((init?.method ?? 'GET') + ' ' + target);
      const body = target.endsWith('/csrf') ? {csrfToken:'synthetic-csrf-token'}
        : target.endsWith('/login') ? {accessToken:'o'.repeat(128),accountId:key,expiresAt:new Date(Date.now()+900000).toISOString()}
        : target.endsWith('/me') ? {accountId:key,displayName:'Synthetic Ops',principalType:'STAFF',purpose:'OPERATIONS',environment:'TEST'}
        : target.endsWith('/sites') ? {sites:[{id:site,code,name:'Test',type:'STATION',state:'ACTIVE',version:1,
          effectiveFrom:'2025-01-01T00:00:00Z',effectiveTo:null,capabilities:['SITE_READ','LINEHAUL_RECEIVING']}]}
        : {items:[],nextAfter:null};
      return Response.json(body);
    };
    await operationsClient.login('ops@example.invalid','synthetic-password');
    await operationsClient.listAssignmentSites();
    await operationsClient.listDeliveryAssignments(code);
    const expected = path + '?limit=25';
    expect(calls.at(-1)).toBe('GET ' + expected);
    const url = origin + calls.at(-1)!.slice(4);
    expect(exactHttps(origin, url, expected)).toBe(true);
    for (const other of [origin + path, url + '&after=' + key, url + '&limit=25', url.replace('41001','41002')])
      expect(exactHttps(origin, other, expected)).toBe(false);
  } finally {
    globalThis.fetch = original;
    if (locks) Object.defineProperty(navigator,'locks',locks);
    else Reflect.deleteProperty(navigator,'locks');
  }
});
test('E binds Web to the same TEST Operations subject as the physical read', () => {
  const staff = '60000000-0000-4000-8000-000000000001';
  const current = {accountId: staff, principalType: 'STAFF', purpose: 'OPERATIONS', environment: 'TEST'};
  requireOpsSubject(staff, courier, current);
  for (const wrong of [null, {}, {...current,accountId: key}, {...current,environment: 'LOCAL'},
    {...current, principalType: 'CUSTOMER'}, {...current, purpose: 'FINANCE'}])
    expect(() => requireOpsSubject(staff, courier, wrong)).toThrow('E_OPS_SESSION_REQUIRED');
  expect(() => requireOpsSubject(staff, staff, current)).toThrow('E_OPS_SESSION_REQUIRED');
});
const scope = { siteId: site, siteCode: page.site.code, stationVersion: page.site.version,
  shipmentId: shipment, courier, labels };

const e: ERelease = { ...scope, assignment:key, version:1, codRelease:true,
  opsAccountId:'60000000-0000-4000-8000-000000000001' };
test('E requires current load, exact receiving versions and prior Courier confirmation', () => {
  const pending: ReleaseWorkspace = { side:'OPS', scans:{parcelIds:[]}, completed:null, canConfirm:false,
    courierConfirmed:true, opsConfirmed:false, load:{reference:{assignmentId:key,assignmentVersion:1},
      courierId:courier, siteId:site, items:checkedPair(scope,page).items} };
  checkPendingRelease({...e,labels:[...labels].reverse()},pending);
  for (const invalid of [{...pending,courierConfirmed:false},{...pending,opsConfirmed:true},
      {...pending,scans:{parcelIds:[second]}},{...pending,load:{...pending.load,siteId:second}},
      {...pending,load:{...pending.load,courierId:second}}])
    expect(() => checkPendingRelease(e,invalid)).toThrow('E_RELEASE_CONTEXT');
  for (const invalid of [{...labels[0],custodyVersion:5},{...labels[0],shipmentId:key},{...labels[0],barcode:'WRONG'}])
    expect(() => checkPendingRelease({...e,labels:[invalid,labels[1]]},pending)).toThrow('E_RELEASE_BINDING');
});
test('E submits two scans in original order and one confirmation with distinct keys', () => {
  const origin='https://127.0.0.1:41001';
  const path=origin+'/api/v1/ops/sites/'+site+'/delivery-assignments/'+key+'/release/';
  const sent:string[]=[];
  for (const index of [0,1,2]) {
    const operation='70000000-0000-4000-8000-00000000000'+index;
    const url=path+(index===2?'confirm':'scans');
    const body=index===2?{loadChecked:true}:{parcelId:labels[index].parcelId,shipmentId:shipment,barcode:labels[index].barcode};
    expect(() => releaseStep(e,index,sent,origin,url,operation,'"2"',body)).toThrow('E_RELEASE_COMMAND');
    expect(() => releaseStep(e,index,sent,origin,url+'?x',operation,'"1"',body)).toThrow('E_RELEASE_COMMAND');
    expect(() => releaseStep(e,index,sent,origin,url,operation,'"1"',{...body,extra:1})).toThrow('E_RELEASE_COMMAND');
    if (index) expect(() => releaseStep(e,index,sent,origin,url,sent[0],'"1"',body)).toThrow('E_RELEASE_COMMAND');
    sent.push(releaseStep(e,index,sent,origin,url,operation,'"1"',body));
  }
  expect(() => releaseStep(e,3,sent,origin,path+'confirm',courier,'"1"',{loadChecked:true})).toThrow('E_RELEASE_COMMAND');
});

if (process.env.E_TEST_STATION_EXAMPLE === '1') test('E reads the serialized Java Station snapshot with reversed labels', () => {
  const observed = JSON.parse(readFileSync('../../backend/target/synthetic-station-example.json', 'utf8'));
  const inbound = { ...observed, courier };
  const response = structuredClone(page);
  Object.assign(response.site, { id: observed.siteId, code: 'TEST-E', version: 7 });
  response.items.forEach((item,index) => {
    item.custodyVersion = index === 0 ? 7 : 9;
    item.shipmentId = observed.shipmentId;
  });
  expect(observed.labels.map((label: {parcelId:string}) => label.parcelId)).toEqual([second,first.parcelId]);
  const pair = checkedPair(inbound, response);
  expect(pair.items.map(i => i.custodyVersion)).toEqual([7,9]);
  expect(pair.items.map(i => i.binding.parcelId)).toEqual([first.parcelId,second]);
  response.items[0].custodyVersion = 5;
  expect(() => checkedPair(inbound, response)).toThrow('E_BINDING');
});

for (const reverse of [false, true]) test('E preserves native order, reverse=' + reverse, () => {
  const input = { ...scope, labels: reverse ? [...labels].reverse() : [...labels] };
  const saved = structuredClone(input);
  const { items, loadLabels } = checkedPair(input, page);
  expect(input).toEqual(saved);
  expect(items.map(i => i.custodyVersion)).toEqual([3,7]);
  expect(loadLabels).toEqual(labels.map(({ parcelId, shipmentId, barcode }) => ({ parcelId,shipmentId,barcode })));
  const body = { courierId: courier, items: items.map(item => ({ ...item.binding, custodyVersion: item.custodyVersion })) };
  expect(checkCommand(items, courier, key, body)).toBe(key);
  for (const wrong of [{ ...body, courierId: site }, { ...body, extra: true }, { ...body, items: body.items.slice(1) },
    { ...body, items: [...body.items].reverse() }, { ...body, items: body.items.map(i => ({ ...i, custodyVersion: 5 })) }])
    expect(() => checkCommand(items, courier, key, wrong)).toThrow('E_ORIGINAL_COMMAND_REQUIRED');
  expect(() => checkCommand(items, courier, null, body)).toThrow('E_ORIGINAL_COMMAND_REQUIRED');
});

test('BL-501 verifies all three original pairs but submits only the selected shipment', () => {
  const batch = structuredClone(page);
  for (const n of [3,4,5,6]) {
    const parcelId = second.slice(0,-1) + n;
    batch.items.push({ ...first, parcelId, shipmentId: shipment.slice(0,-1) + (n <= 4 ? 2 : 3),
      barcode: 'AP-P-' + parcelId.replaceAll('-', '') });
  }
  batch.totalHeld = 6;
  const batchHeld = batch.items.map(({ parcelId, shipmentId, barcode, custodyVersion }) =>
    ({ parcelId, shipmentId, barcode, custodyVersion }));
  expect(() => checkedPair(scope,batch)).toThrow();
  expect(() => checkedPair({...scope,batchHeld},page)).toThrow();
  for (const offset of [0,2,4]) {
    const selected = batchHeld.slice(offset,offset + 2);
    const candidate = {...scope, shipmentId:selected[0].shipmentId,labels:selected,batchHeld};
    const {items,loadLabels} = checkedPair(candidate,batch);
    expect(items.map(i => i.binding.parcelId)).toEqual(selected.map(i => i.parcelId));
    expect(loadLabels.map(i => i.shipmentId)).toEqual(selected.map(i => i.shipmentId));
    batch.items[offset].status = 'INELIGIBLE';
    batch.items[offset].reasons = ['ACTIVE_ASSIGNMENT'];
    expect(() => checkedPair(candidate,batch)).toThrow('E_BINDING');
  }
  for (const change of [{shipmentId:key},{custodyVersion:11},{parcelId:second}]) {
    const changed = [...batchHeld.slice(0,5), {...batchHeld[5],...change}];
    expect(() => checkedPair({...scope,batchHeld:changed},batch)).toThrow('E_BATCH_SCOPE');
  }
});

test('E rejects mismatched Station, receipt, parcel or eligibility before submission', () => {
  for (const wrong of [{ ...scope, siteId: courier }, { ...scope, siteCode: 'ELSEWHERE' }, { ...scope, stationVersion: 2 },
    { ...scope, shipmentId: courier }, { ...scope, labels: labels.slice(1) }, { ...scope, labels: [...labels,labels[0]] },
    { ...scope, labels: [labels[0],labels[0]] }, { ...scope, courier: '' },
    ...[{ custodyVersion: 5 }, { shipmentId: courier }, { barcode: 'bad' }, { parcelId: courier }].map(change =>
      ({ ...scope, labels: [{ ...labels[0], ...change },labels[1]] }))])
    expect(() => checkedPair(wrong,page)).toThrow();
  for (const bad of [{ ...page, totalHeld: 3 }, { ...page, nextAfter: second }, { ...page, items: [first, first] },
    { ...page, items: [{ ...first, status: 'INELIGIBLE', reasons: ['ACTIVE_ASSIGNMENT'] },page.items[1]] },
    { ...page, items: [{ ...first, status: 'UNKNOWN', reasons: ['RESTRICTION_SOURCE_INCOMPLETE'] },page.items[1]] }])
    expect(() => checkedPair(scope,bad)).toThrow();
});

test('E requires exact HTTPS origin and query', () => {
  const origin = 'https://127.0.0.1:44001', path = '/api/v1/ops/sites/' + site + '/delivery-eligibility?limit=25';
  expect(exactHttps(origin,origin+path,path)).toBe(true);
  for (const bad of [origin+path+'&after='+second,origin+path+'#a','https://127.0.0.1:44002'+path,'http://127.0.0.1:44001'+path])
    expect(exactHttps(origin,bad,path)).toBe(false);
});

test('E refuses an unknown outcome even after restart and retains only the original synthetic command', ({}, info) => {
  const journal = info.outputPath('test-command.json');
  const { items } = checkedPair(scope, page);
  const body = { courierId: courier, items: items.map(i => ({ ...i.binding, custodyVersion: i.custodyVersion })) };
  expect(() => recordOnce(journal, scope, items, key, { ...body, courierId: site })).toThrow();
  expect(existsSync(journal)).toBe(false);
  recordOnce(journal, scope, items, key, body);
  for (const next of [key, site]) expect(() => recordOnce(journal, scope, items, next, body)).toThrow();
  expect(JSON.parse(readFileSync(journal, 'utf8'))).toEqual({ siteId: site, stationVersion: 1, operationKey: key, body });
});
