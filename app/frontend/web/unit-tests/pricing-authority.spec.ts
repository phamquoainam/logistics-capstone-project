import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import { bookedService } from '../src/customer/pilot-locations';
import { pricingCatalog, pricingPreview } from '../src/customer/pricing-data';
const actor = '10000000-0000-4000-8000-000000000001', key = '20000000-0000-4000-8000-000000000001';
function fixture(subject: Record<string, unknown> = {}, responder?: (path: string) => Response) {
  const calls: { path: string; init: RequestInit }[] = [], now = Date.parse('2026-12-02T00:00:00Z');
  const client = createStaffClient({ now: () => now, lock: work => work(), fetch: async (input, init = {}) => {
    const path = String(input); calls.push({ path, init });
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-pricing-challenge-12345' });
    if (path.endsWith('/refresh') || path.endsWith('/login')) return Response.json({ accessToken: 'p'.repeat(128), accountId: actor, expiresAt: '2026-12-02T00:15:00Z' });
    if (path.endsWith('/me')) return Response.json({ accountId: actor, principalType: 'STAFF', purpose: 'PRICING', environment: 'TEST', permissions: [], permissionVersion: 'a'.repeat(64), ...subject });
    return responder?.(path) ?? Response.json({ outcome: 'SCOPED_TEST_ONLY' });
  } }, 'PRICING'); return { client, calls };
}
test('Pricing reuses Staff engine with isolated endpoints and cannot send bearer to Support or Ops', async () => {
  const f = fixture(); await f.client.initialize(); expect(f.client.getSnapshot().subject?.purpose).toBe('PRICING');
  const before = f.calls.length;
  await expect(f.client.readSupportQueue()).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  await expect(async () => f.client.operationsRequest('ops/sites', v => v)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' }); expect(f.calls).toHaveLength(before);
  await f.client.pricingRequest('pricing-operations/tariffs', v => v, 'POST', { synthetic: true }, key);
  const write = f.calls.at(-1)!; expect(write.path).toBe('/api/v1/pricing-operations/tariffs'); expect(write.init.headers).toMatchObject({ 'Idempotency-Key': key, 'X-CSRF-Token': 'synthetic-pricing-challenge-12345' }); expect(write.init.headers).not.toHaveProperty('If-Match');
  expect(f.calls.every(c => c.path.startsWith('/api/v1/pricing-'))).toBe(true);
});
test('Pricing rejects wrong purpose, injected displayName and duplicate scoped permissions', async () => {
  const permission = { scope: { serviceCode: 'ROAD_STANDARD', datasetVersion: 'ARGO-SIM-COVERAGE-1', originCode: 'SIM-A1', destinationCode: 'SIM-A2' }, permission: 'TARIFF_DRAFT', version: 1 };
  for (const override of [{ purpose: 'SUPPORT' }, { displayName: 'Forged profile' }, { permissions: [permission, permission] }, { permissions: [{ ...permission, scope: { ...permission.scope, originCode: null } }] }]) {
    const f = fixture(override); await f.client.initialize(); expect(f.client.getSnapshot().status).toBe('guest'); expect(f.client.getSnapshot().subject).toBeNull();
  }
});
test('Pricing explicit mutation retry preserves original key and never retries transport loss automatically', async () => {
  let writes = 0; const f = fixture({}, () => { writes++; throw new Error('synthetic lost response'); }); await f.client.initialize();
  const call = () => f.client.pricingRequest('pricing-operations/tariffs/' + actor, v => v, 'PATCH', { synthetic: true }, key, 7);
  await expect(call()).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' }); expect(writes).toBe(1); await expect(call()).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  const mutations = f.calls.filter(c => c.init.method === 'PATCH'); expect(mutations).toHaveLength(2); expect(mutations[0].init.body).toBe(mutations[1].init.body); expect(mutations[0].init.headers).toMatchObject({ 'Idempotency-Key': key, 'If-Match': '"v7"' });
});
test('Pricing parser rejects incomplete catalog, unsafe money and inconsistent preview total', () => {
  expect(() => pricingCatalog({ routes: [], policy: {} })).toThrow();
  const preview = { feeLines: [{ parcelNumber: 1, actualGrams: 700, chargeableGrams: 1000, feeVnd: 28000 }], totalVnd: 28000, currency: 'VND', taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' };
  expect(pricingPreview(preview).totalVnd).toBe(28000); expect(() => pricingPreview({ ...preview, totalVnd: 1 })).toThrow(); expect(() => pricingPreview({ ...preview, totalVnd: Number.MAX_SAFE_INTEGER + 1 })).toThrow();
});

test('Pricing binds service queries and rejects duplicate or unknown service codes', async () => {
  const f = fixture();
  await f.client.initialize();
  const path = 'pricing-operations/tariffs?page=0&serviceCode=ROAD_ECO';
  await f.client.pricingRequest(path, v => v);
  expect(f.calls.at(-1)?.path).toBe('/api/v1/' + path);
  const before = f.calls.length;
  for (const suffix of ['&serviceCode=ROAD_EXPRESS', '_OTHER', '&account=external']) {
    await expect(async () => f.client.pricingRequest(path + suffix, v => v)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  }
  expect(f.calls).toHaveLength(before);
});

test('Published service labels remain bound to complete version IDs', () => {
  const suffix = '1A2B3C4D-1111-2222-3333-444455556666';
  for (const name of ['STANDARD', 'ECO', 'EXPRESS']) {
    expect(bookedService('ARGO-ROAD-' + name + '-' + suffix)).toBe('ROAD_' + name);
  }
  expect(bookedService('ARGO-ROAD-TARIFF-1')).toBe('ROAD_STANDARD');
  expect(bookedService('ARGO-ROAD-EXPRESS-' + suffix + 'F')).toBeUndefined();
});

test('Local prices require both exact amounts and a local route on the selected service', () => {
  const scope = { serviceCode: 'ROAD_ECO', datasetVersion: 'DATA', originCode: 'A', destinationCode: 'B' };
  const routes = [{ scope, classification: 'LOCAL' }];
  const policy = { version: 'ECO-1', intraFirstVnd: 10, intraStepVnd: 2, interFirstVnd: 20, interStepVnd: 4, stepGrams: 500, volumetricDivisor: 5000, maxParcels: 5, maxActualGrams: 20000, maxDimensionMm: 1000, maxGirthMm: 2000, ttlSeconds: 900, taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' };
  const local = { firstVnd: 7, stepVnd: 1 };
  expect(pricingCatalog({ routes, policy: { ...policy, local } }).policy.local).toEqual(local);
  expect(() => pricingCatalog({ routes, policy })).toThrow();
  for (const invalid of [{ firstVnd: 7 }, { ...local, stepVnd: 0 }, { ...local, firstVnd: Number.MAX_SAFE_INTEGER + 1 }]) {
    expect(() => pricingCatalog({ routes, policy: { ...policy, local: invalid } })).toThrow();
  }
});
