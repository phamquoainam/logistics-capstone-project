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
