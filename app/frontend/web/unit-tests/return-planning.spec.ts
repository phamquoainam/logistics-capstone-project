import { test, expect } from '@playwright/test';
import { createStaffClient } from '../src/customer/staff-client';
import { parseReturnPlan, parseReturnPlanReceipt, type ReturnPlanCommand } from '../src/customer/return-planning';

const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const owner = { accountId: id(1), stationId: id(2), returnId: id(3), shipmentId: id(4) };
const route = { destinationSiteId: id(5), linkId: id(6), linkVersion: 1, originSiteVersion: 1, destinationSiteVersion: 2 };
const command: ReturnPlanCommand = { ...owner, key: id(7), version: 3, command: { operation: 'SORT', input: { parcelId: id(8), handlingVersion: 1, route } } };
const view = { returnId: owner.returnId, returnVersion: 2, shipmentId: owner.shipmentId, stationCode: 'FINAL',
  route: { reference: route, destinationCode: 'ORIGIN', serviceCode: 'STANDARD' },
  parcels: [{ parcelId: id(8), handlingVersion: 1, expectedVersion: 3, decisionId: null, decisionVersion: null, allocated: false, canWrite: true }],
  manifests: [], nextAfter: null, canCreateManifest: true, manifest: null, trip: null, drivers: [] };
const receipt = { returnId: owner.returnId, returnVersion: 2, shipmentId: owner.shipmentId, operation: 'SORT', targetId: id(9), targetVersion: 4, state: 'SORTED' };
function fixture(enabled = true) {
  const calls: { path: string; body: unknown; headers: Headers }[] = [];
  const identity = { accountId: owner.accountId, environment: 'TEST' };
  let respond: (path: string) => Response | Promise<Response> = path => Response.json(path.endsWith('/current') ? view : receipt, { headers: { 'Cache-Control': 'no-store' } });
  const now = Date.parse('2026-12-25T05:00:00Z');
  const client = createStaffClient({ physicalReturnsTest: enabled, now: () => now, lock: work => work(), fetch: async (path, init) => {
    const url = String(path);
    if (url.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-planning-csrf-challenge' });
    if (url.endsWith('/refresh') || url.endsWith('/login')) return Response.json({ accountId: identity.accountId, accessToken: 'o'.repeat(128), expiresAt: new Date(now + 900000).toISOString() });
    if (url.endsWith('/me')) return Response.json({ ...identity, displayName: 'Synthetic Operations', principalType: 'STAFF', purpose: 'OPERATIONS' });
    if (url.endsWith('/logout')) return new Response(null, { status: 204 });
    expect(init?.method).toBe('POST'); expect(init?.cache).toBe('no-store'); expect(url).not.toContain('?');
    calls.push({ path: url, body: JSON.parse(String(init?.body)), headers: new Headers(init?.headers) });
    return respond(url);
  } }, 'OPERATIONS');
  return { client, calls, identity, respond: (f: typeof respond) => { respond = f; } };
}
test('current planning reads real selected scope without a command key or authority facts', async () => {
  const f = fixture(); await f.client.initialize();
  expect(await f.client.returnPlanning(owner, { manifestId: null, afterManifest: null })).toEqual(view);
  expect(f.calls[0].body).toEqual({ returnVersion: 2, shipmentId: owner.shipmentId, manifestId: null, afterManifest: null });
  expect(f.calls[0].headers.get('Idempotency-Key')).toBeNull();
  expect(f.calls[0].headers.get('Authorization')).toBe('Bearer ' + 'o'.repeat(128));
});
test('command uses exact revision and readonly recovery retains its original payload after response loss', async () => {
  const f = fixture(); await f.client.initialize(); f.respond(() => { throw Error('simulated response loss'); });
  await expect(f.client.returnPlanningCommand(command)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  expect(f.client.returnPlanningPending(owner.returnId)).toEqual(command);
  expect(f.calls[0].headers.get('If-Match')).toBe('"i3"'); expect(f.calls[0].headers.get('Idempotency-Key')).toBe(command.key);
  expect(f.calls[0].body).toEqual({ returnVersion: 2, shipmentId: owner.shipmentId, ...command.command, acknowledged: true });
  await expect(f.client.returnPlanningCommand(command)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  await expect(f.client.returnPlanning(owner, { manifestId: null, afterManifest: null })).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  await expect(f.client.returnPlanningCommand({ ...command, version: 4 }, true)).rejects.toMatchObject({ code: 'LOOKUP_REQUIRED' });
  f.respond(() => new Response(null, { status: 204, headers: { 'Cache-Control': 'no-store' } }));
  expect(await f.client.returnPlanningCommand(command, true)).toBeUndefined();
  f.respond(() => Response.json(receipt, { headers: { 'Cache-Control': 'no-store' } }));
  expect(await f.client.returnPlanningCommand(command, true)).toEqual(receipt);
  expect(f.client.returnPlanningPending(owner.returnId)).toBeUndefined();
  expect(f.calls.filter(c => c.path.endsWith('/command'))).toHaveLength(1);
});
test('scope, flags, default off and changed session cannot disclose or send a command', async () => {
  const off = fixture(false); await off.client.initialize();
  await expect(off.client.returnPlanningCommand(command)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' }); expect(off.calls).toEqual([]);
  const f = fixture(); await f.client.initialize();
  await expect(f.client.returnPlanningCommand({ ...command, accountId: id(10) })).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
  await expect(f.client.returnPlanningCommand({ ...command, version: -1 })).rejects.toMatchObject({ code: 'VALIDATION_FAILED' }); expect(f.calls).toEqual([]);
  f.respond(() => { throw Error('simulated response loss'); }); await expect(f.client.returnPlanningCommand(command)).rejects.toThrow();
  await f.client.logout(); expect(f.client.returnPlanningPending(owner.returnId)).toBeUndefined();
  f.identity.accountId = id(10); await f.client.login('synthetic@example.invalid', 'synthetic-password');
  await expect(f.client.returnPlanningCommand(command, true)).rejects.toMatchObject({ code: 'AUTHORITY_REQUIRED' });
});
test('untrusted response cannot leak command keys, extra metadata or wrong resources', async () => {
  const f = fixture(); await f.client.initialize();
  for (const v of [{ ...view, returnId: id(10) }, { ...view, shipmentId: id(10) }, { ...view, actorId: id(10) },
    { ...view, parcels: [view.parcels[0], view.parcels[0]] }, { ...view, route: { ...view.route, reference: { ...route, linkVersion: 0 } } }])
    expect(() => parseReturnPlan(v, owner)).toThrow();
  for (const r of [{ ...receipt, key: command.key }, { ...receipt, targetVersion: 5 }, { ...receipt, operation: 'TRIP_CREATE' }, { ...receipt, state: 'ASSIGNED' }])
    expect(() => parseReturnPlanReceipt(r, command)).toThrow();
  f.respond(() => Response.json(view));
  await expect(f.client.returnPlanning(owner, { manifestId: null, afterManifest: null })).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  f.respond(() => Response.json(receipt, { status: 202, headers: { 'Cache-Control': 'no-store' } }));
  await expect(f.client.returnPlanningCommand(command)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  expect(f.client.returnPlanningPending(owner.returnId)).toEqual(command);
});
test('manifest and trip recovery require their exact operation, version and result', () => {
  for (const c of [
    { ...command, version: 0, command: { operation: 'MANIFEST_CREATE', input: { manifestId: null, route, items: [{ parcelId: id(8), decisionId: id(9), decisionVersion: 4, handlingVersion: 1 }] } } },
    { ...command, version: 1, command: { operation: 'MANIFEST_SEAL', input: { manifestId: id(11), route, items: [{ parcelId: id(8), decisionId: id(9), decisionVersion: 4, handlingVersion: 1 }] } } },
    { ...command, version: 0, command: { operation: 'TRIP_CREATE', input: { manifestId: id(11), manifestVersion: 2, sealId: id(12), driverId: id(13) } } },
  ] as ReturnPlanCommand[]) {
    const result = { ...receipt, operation: c.command.operation, targetId: id(11), targetVersion: c.version + 1,
      state: ({ MANIFEST_CREATE: 'DRAFT', MANIFEST_SEAL: 'SEALED', TRIP_CREATE: 'ASSIGNED' } as Record<string,string>)[c.command.operation] };
    expect(parseReturnPlanReceipt(result, c)).toEqual(result);
    expect(() => parseReturnPlanReceipt({ ...result, state: 'RETURNED' }, c)).toThrow();
  }
});
