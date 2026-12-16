import { createCourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';
import { parsePickupDetail, validPickupSelection, type PickupDetail, type PickupSelection } from '../src/features/pickup/courierPickup';
import { CourierPickupService } from '../src/features/pickup/courierPickupService';

const id = (n: number) => `00000000-0000-4000-8000-${String(n).padStart(12, '0')}`;
const selected: PickupSelection = {
  assignmentId: id(1), assignmentVersion: 1, stationId: id(2), parcelCount: 2, state: 'OPEN',
  slot: { start: '2026-12-16T01:00:00Z', end: '2026-12-16T02:00:00Z', zone: 'Asia/Ho_Chi_Minh' },
};
function response(): PickupDetail {
  return { ...selected, shipmentId: id(3), parcels: [{ parcelId: id(4), scanId: id(6) }, { parcelId: id(5), scanId: null }],
    pickupAddress: { addressLine: 'Synthetic', locality: 'Ward', administrativeArea: 'Province' } };
}
function client(body: unknown, cache = 'no-store', tag = '"1"', status = 200) {
  const json = jest.fn(async () => body);
  const fetchImpl = jest.fn(async () => ({ status, json,
    headers: { get: (key: string) => ({ 'Cache-Control': cache, ETag: tag }[key] ?? null) },
  } as unknown as Response));
  const api = createCourierNativeApiClient({ baseUrl: 'https://native.example.test', fetchImpl });
  return { api, json, fetchImpl };
}

function session() {
  let snapshot: CourierAuthSnapshot = { status: 'AUTHENTICATED', accountId: id(7), notice: null,
    sites: [{ id: id(2), type: 'STATION', name: 'Station', code: 'A', version: 1 }],
    subject: { accountId: id(7), securityVersion: 1, displayName: 'Test' } };
  const listeners = new Set<(s: CourierAuthSnapshot) => void>();
  return { getSnapshot: () => snapshot, listeners,
    subscribe: (listener: (s: CourierAuthSnapshot) => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; },
    runAuthenticated: <T,>(request: (token: string) => Promise<T>) => request('test-access'),
    replace: (next: CourierAuthSnapshot) => { snapshot = next; listeners.forEach(listener => listener(snapshot)); } };
}

describe('CUR-05 private detail', () => {
  it('reads an explicit assignment without a cookie, body, local cache or address in the request', async () => {
    const { api, fetchImpl } = client(response(), 'private, no-store');
    const auth = session();
    const service = new CourierPickupService(api, auth);
    for (let i = 0; i < 2; i++) expect(await service.detail(selected)).toEqual(response());
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(fetchImpl).toHaveBeenCalledWith(`https://native.example.test/api/v1/courier/pickup-assignments/${id(1)}`,
      { method: 'GET', credentials: 'omit', headers: { Accept: 'application/json', Authorization: 'Bearer test-access', 'Cache-Control': 'no-store' } });
    expect(auth.listeners.size).toBe(0);
    expect(validPickupSelection(response())).toBe(false);
  });

  it('requires a matching strong ETag and a no-store response before reading private data', async () => {
    for (const [cache, tag] of [['no-cache', '"1"'], ['x-no-store', '"1"'], ['no-store', 'W/"1"'], ['no-store', '"2"']]) {
      const { api, json } = client(response(), cache, tag);
      await expect(api.getCourierPickupDetail!('access', selected)).rejects.toMatchObject({ status: 502 });
      expect(json).not.toHaveBeenCalled();
    }
  });

  it('binds the whole open selection and refuses extra fields and contact data', () => {
    const base = response();
    for (const changed of [{ assignmentId: id(10) }, { assignmentVersion: 2 }, { stationId: id(20) }, { state: 'COLLECT' },
      { state: 'FAIL' }, { slot: { ...selected.slot, zone: 'UTC' } }, { parcelCount: 1 }, { phone: 'private' },
      { pickupAddress: null }, { pickupAddress: { ...base.pickupAddress, name: 'private' } },
      { pickupAddress: { ...base.pickupAddress, locality: ' leading' } },
      { pickupAddress: { ...base.pickupAddress, addressLine: 'x'.repeat(501) } },
      { pickupAddress: { ...base.pickupAddress, administrativeArea: 'invalid\ntext' } }]) {
      expect(() => parsePickupDetail({ ...base, ...changed }, selected)).toThrow('INVALID_PICKUP_RESPONSE');
    }
  });

  it('rejects a partial set, repeated parcel or scan, and raw labels in the response', () => {
    const base = response(), [left, right] = base.parcels;
    for (const parcels of [[left], [left, left], [left, { ...right, scanId: left.scanId }],
      [left, { ...right, barcode: 'private' }], [left, { ...right, scanId: '' }]]) {
      expect(() => parsePickupDetail({ ...base, parcels }, selected)).toThrow('INVALID_PICKUP_RESPONSE');
    }
  });

  it('never sends an invalid selection or requests work from outside the current Station', async () => {
    const { api, fetchImpl } = client(response());
    const auth = session(), service = new CourierPickupService(api, auth);
    for (const bad of [response(), { ...selected, assignmentId: '../other' },
      { ...selected, slot: { ...selected.slot, end: selected.slot.start } }]) {
      await expect(service.detail(bad)).rejects.toMatchObject({ status: 400 });
    }
    auth.replace({ ...auth.getSnapshot(), sites: [] });
    await expect(service.detail(selected)).rejects.toMatchObject({ status: 403 });
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it('drops late responses across a change and restoration of the session or scope', async () => {
    const auth = session(), initial = auth.getSnapshot();
    for (const change of [{ sites: [] }, { accountId: id(8) }, { subject: { ...initial.subject!, securityVersion: 2 } },
      { sites: [{ ...initial.sites[0], version: 2 }] }, { status: 'SIGNING_OUT' as const }]) {
      const service = new CourierPickupService(client(response()).api, auth);
      const pending = service.detail(selected);
      auth.replace({ ...initial, ...change });
      auth.replace(initial);
      await expect(pending).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
      expect(auth.listeners.size).toBe(0);
    }
  });

  it('dismissal, supersession and disposal prevent a late address from reopening detail', async () => {
    const auth = session(), service = new CourierPickupService(client(response()).api, auth);
    const old = service.detail(selected);
    const current = service.detail(selected);
    await expect(old).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    await expect(current).resolves.toEqual(response());
    const closing = service.detail(selected);
    service.dismiss();
    await expect(closing).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    const final = service.detail(selected);
    service.dispose();
    await expect(final).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    expect(auth.listeners.size).toBe(0);
  });

  it('preserves denial, missing and unavailable outcomes without serving a previous detail', async () => {
    for (const status of [401, 403, 404, 503]) {
      const { api } = client({ code: status === 403 ? 'AUTHORITY_REQUIRED' : 'DENIED' }, 'no-store', '"1"', status);
      const auth = session();
      await expect(new CourierPickupService(api, auth).detail(selected)).rejects.toMatchObject({
        status, code: status === 403 ? 'PICKUP_TASK_FORBIDDEN' : 'DENIED' });
      expect(auth.listeners.size).toBe(0);
    }
  });
});

describe('CUR-05 command receipts', () => {
  const path = 'https://native.example.test/api/v1/courier/pickup-assignments/' + id(1);
  const base = { operationKey: id(11), assignmentId: id(1), assignmentVersion: 1 };
  const recordedAt = '2026-12-16T01:05:00Z';
  const scan = { ...base, kind: 'SCAN', parcelId: id(5) } as const;
  const scanInput = { kind: 'SCAN', body: { parcelId: id(5), shipmentId: id(3), barcode: 'AP-P-' + id(5).replace(/-/g, '') } } as const;
  const scanned = { ...scan, recordedAt, scanId: id(8) };
  const collect = { ...base, kind: 'COLLECT' } as const;
  const failure = { ...base, kind: 'FAIL', reason: 'INACCESSIBLE' } as const;

  it('sends only the exact scan with a strong version and recovers without resending a barcode', async () => {
    const { api, fetchImpl } = client(scanned);
    const service = new CourierPickupService(api, session());
    await expect(service.submit(selected, response(), scan, scanInput)).resolves.toEqual(scanned);
    expect(fetchImpl).toHaveBeenCalledWith(path + '/scans', {
      method: 'POST', credentials: 'omit', body: JSON.stringify(scanInput.body),
      headers: { Accept: 'application/json', 'Content-Type': 'application/json', Authorization: 'Bearer test-access',
        'Cache-Control': 'no-store', 'Idempotency-Key': id(11), 'If-Match': '"1"' },
    });
    await expect(service.recover(selected, scan)).resolves.toEqual(scanned);
    expect(fetchImpl).toHaveBeenLastCalledWith(path + '/commands/' + id(11), {
      method: 'GET', credentials: 'omit', headers: { Accept: 'application/json', Authorization: 'Bearer test-access', 'Cache-Control': 'no-store' },
    });
  });

  it('blocks cross-shipment, duplicate, partial and unbound observations before writing', async () => {
    const { api, fetchImpl } = client(scanned);
    const service = new CourierPickupService(api, session());
    for (const change of [{ shipmentId: id(9) }, { barcode: 'manual' }, { parcelId: id(4) }, { actor: id(9) }]) {
      await expect(service.submit(selected, response(), scan, { kind: 'SCAN', body: { ...scanInput.body, ...change } }))
        .rejects.toMatchObject({ status: 400 });
    }
    for (const scanIds of [[], [id(6)], [id(6), id(6)], [id(6), id(8)]]) {
      await expect(service.submit(selected, response(), collect, { kind: 'COLLECT', body: { received: true, scanIds } }))
        .rejects.toMatchObject({ status: 400 });
    }
    await expect(service.submit(selected, response(), { ...scan, assignmentVersion: 2 }, scanInput)).rejects.toMatchObject({ status: 400 });
    const extra = { ...scan, pickupAddress: response().pickupAddress };
    await expect(service.recover(selected, extra)).rejects.toMatchObject({ status: 400 });
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it('binds the whole scan set and keeps a failure distinct from a collection', async () => {
    const detail = response();
    detail.parcels[1].scanId = id(8);
    const body = { received: true as const, scanIds: [id(8), id(6)] };
    const ok = client({ ...collect, recordedAt });
    const service = new CourierPickupService(ok.api, session());
    await expect(service.submit(selected, detail, collect, { kind: 'COLLECT', body })).resolves.toEqual({ ...collect, recordedAt });
    expect(ok.fetchImpl).toHaveBeenCalledWith(path + '/confirm', expect.objectContaining({ body: JSON.stringify(body) }));
    const fail = client({ ...failure, recordedAt });
    const outcome = await new CourierPickupService(fail.api, session()).submit(selected, response(), failure,
      { kind: 'FAIL', body: { reason: 'INACCESSIBLE' } });
    expect(outcome).toEqual({ ...failure, recordedAt });
    expect(fail.fetchImpl).toHaveBeenCalledWith(path + '/failures', expect.objectContaining({ body: '{"reason":"INACCESSIBLE"}' }));
    await expect(service.recover(selected, failure)).rejects.toMatchObject({ status: 502 });
  });

  it('keeps a missing original key unknown and never falls back to POST', async () => {
    const { api, fetchImpl } = client({ code: 'RESOURCE_NOT_FOUND' }, 'no-store', '"1"', 404);
    const service = new CourierPickupService(api, session());
    for (let i = 0; i < 2; i++) {
      await expect(service.recover(selected, scan)).rejects.toMatchObject({ status: 404, code: 'PICKUP_OUTCOME_UNKNOWN' });
      expect(fetchImpl).toHaveBeenLastCalledWith(path + '/commands/' + scan.operationKey, expect.objectContaining({ method: 'GET' }));
    }
    expect(fetchImpl).toHaveBeenCalledTimes(2);
  });

  it('rejects wrong receipt, unsolicited proof, bad headers and stale responses on both paths', async () => {
    for (const change of [{ recordedAt: 'invalid' }, { operationKey: id(3) }, { assignmentVersion: 2 }, { assignmentId: id(2) },
      { kind: 'COLLECT' }, { scanId: null }, { parcelId: id(4) }, { proofId: id(4) }, { barcode: scanInput.body.barcode }]) {
      const service = new CourierPickupService(client({ ...scanned, ...change }).api, session());
      await expect(service.recover(selected, scan)).rejects.toMatchObject({ status: 502 });
      await expect(service.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ status: 502 });
    }
    for (const [cache, tag] of [['private', '"1"'], ['no-store', 'W/"1"']]) {
      const { api, json } = client(scanned, cache, tag);
      const service = new CourierPickupService(api, session());
      await expect(service.submit(selected, response(), scan, scanInput)).rejects.toMatchObject({ status: 502 });
      await expect(service.recover(selected, scan)).rejects.toMatchObject({ status: 502 });
      expect(json).not.toHaveBeenCalled();
    }
    const auth = session();
    const service = new CourierPickupService(client(scanned).api, auth);
    const pending = service.submit(selected, response(), scan, scanInput);
    auth.replace({ ...auth.getSnapshot(), sites: [] });
    await expect(pending).rejects.toMatchObject({ code: 'PICKUP_SELECTION_CHANGED' });
    await expect(service.recover(selected, scan)).rejects.toMatchObject({ status: 403 });
    expect(auth.listeners.size).toBe(0);
  });
});
