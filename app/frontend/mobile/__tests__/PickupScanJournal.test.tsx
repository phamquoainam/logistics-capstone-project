import { mockDb, mockKeys } from '../test-support/encryptedSqlite';
import { pickupScanJournal } from '../src/platform/secure-storage/pickupScanJournal';
import { PickupScanQueue } from '../src/features/pickup/pickupScanQueue';
import { CourierApiError } from '../src/platform/api/courierNativeApi';
import type { PickupSelection } from '../src/features/pickup/courierPickup';

const id = (n: number) => '10000000-0000-4000-8000-' + String(n).padStart(12, '0');
const owner = { accountId: id(1), origin: 'https://native.example.test' };
const task: PickupSelection = { stationId: id(2), assignmentId: id(3), assignmentVersion: 1,
  parcelCount: 1, state: 'OPEN', slot: { start: '2026-12-16T01:00:00Z', end: '2026-12-16T02:00:00Z', zone: 'UTC' } };
const body = { shipmentId: id(4), parcelId: id(5), barcode: 'AP-P-' + id(5).replace(/-/g, '') };
const save = () => new PickupScanQueue(pickupScanJournal).enqueue(owner, task, {
  ...task, shipmentId: id(4), parcels: [{ parcelId: id(5), scanId: null }],
  pickupAddress: { addressLine: 'Synthetic', locality: 'Ward', administrativeArea: 'Province' },
}, { kind: 'SCAN', body }, () => {});
const dump = () => JSON.stringify(mockDb.prepare('SELECT * FROM scans').all());
afterAll(() => mockDb.close());
afterEach(() => { jest.restoreAllMocks(); mockDb.exec('DROP TABLE IF EXISTS scans'); mockKeys.clear(); });

it('rejects an unknown operation without creating storage or undoing other scans’ expiry', async () => {
  const clock = jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
  const read = jest.fn(), write = jest.fn();
  const attempt = () => new PickupScanQueue(pickupScanJournal).beginSync(owner, task.stationId, id(17), {
    recoverCourierPickup: read, commandCourierPickup: write, getCourierPickupDetail: jest.fn(),
  })('test-access', () => {});
  await expect(attempt()).rejects.toThrow('PICKUP_QUEUE_INVALID');
  expect(mockKeys.size).toBe(0);
  expect(dump()).toBe('[]');
  const { lookup } = await save();
  clock.mockReturnValue(1800000000000 + 86_400_000);
  await expect(attempt()).rejects.toThrow('PICKUP_QUEUE_INVALID');
  await pickupScanJournal.change(owner, rows => {
    expect(rows).toEqual([expect.objectContaining({ lookup, payload: null, attempts: 0,
      outcome: { state: 'CONFLICT', reason: 'EXPIRED' } })]);
  });
  expect(read).not.toHaveBeenCalled();
  expect(write).not.toHaveBeenCalled();
});

it('keeps a scan expired when a duplicate is rejected at 24 hours and the clock moves back', async () => {
  const start = 1800000000000;
  const clock = jest.spyOn(Date, 'now').mockReturnValue(start);
  const { lookup } = await save();
  clock.mockReturnValue(start + 86_400_000);
  await expect(save()).rejects.toThrow('PICKUP_ALREADY_QUEUED');
  clock.mockReturnValue(start + 2000);
  await pickupScanJournal.change(owner, rows => {
    expect(rows).toEqual([expect.objectContaining({ lookup, payload: null, attempts: 0,
      outcome: { state: 'CONFLICT', reason: 'EXPIRED' } })]);
  });
  const read = jest.fn().mockRejectedValue(new CourierApiError({
    fromHttpResponse: true, status: 404, code: 'RESOURCE_NOT_FOUND', requestId: id(12),
  }));
  const detail = jest.fn(), write = jest.fn();
  const sync = new PickupScanQueue(pickupScanJournal).beginSync(owner, task.stationId, lookup.operationKey, {
    recoverCourierPickup: read, getCourierPickupDetail: detail, commandCourierPickup: write,
  });
  await expect(sync('test-access', () => {})).resolves.toMatchObject({ outcome: { reason: 'EXPIRED' } });
  expect(read).toHaveBeenCalledWith('test-access', lookup);
  expect(detail).not.toHaveBeenCalled();
  expect(write).not.toHaveBeenCalled();
});

it('persists expiry even when an old receipt loses the race against a newer attempt', async () => {
  const start = 1800000000000;
  const clock = jest.spyOn(Date, 'now').mockReturnValue(start);
  const { lookup } = await save();
  const write = jest.fn();
  const sync = () => new PickupScanQueue(pickupScanJournal).beginSync(owner, task.stationId, lookup.operationKey, {
    getCourierPickupDetail: jest.fn(), commandCourierPickup: write, recoverCourierPickup: read,
  })('test-access', () => {});
  const read = jest.fn().mockImplementationOnce(async () => {
    clock.mockReturnValue(start + 2000);
    await expect(sync()).rejects.toThrow('offline');
    clock.mockReturnValue(start + 86_400_000);
    return { ...lookup, scanId: id(9), recordedAt: '2026-12-16T01:05:00Z' };
  }).mockRejectedValueOnce(new Error('offline'));
  await expect(sync()).rejects.toThrow('PICKUP_SYNC_SUPERSEDED');
  expect(write).not.toHaveBeenCalled();
  await pickupScanJournal.change(owner, rows => {
    expect(rows).toEqual([expect.objectContaining({ lookup, payload: null, attempts: 2,
      outcome: { state: 'CONFLICT', reason: 'EXPIRED' } })]);
  });
});

it('rechecks encrypted SQLite after a newer instance finds the server receipt during a delayed task read', async () => {
  const clock = jest.spyOn(Date, 'now').mockReturnValue(1800000000000);
  const { lookup } = await save();
  const receipt = { ...lookup, scanId: id(9), recordedAt: '2026-12-16T01:05:00Z' };
  let entered!: () => void, release!: () => void;
  const started = new Promise<void>(resolve => { entered = resolve; });
  const paused = new Promise<void>(resolve => { release = resolve; });
  const read = jest.fn(async () => receipt).mockRejectedValueOnce(new CourierApiError({
    fromHttpResponse: true, status: 404, code: 'RESOURCE_NOT_FOUND', requestId: id(12),
  }));
  const write = jest.fn(async () => receipt);
  const sync = () => new PickupScanQueue(pickupScanJournal).beginSync(owner, task.stationId, lookup.operationKey, {
    recoverCourierPickup: read, commandCourierPickup: write,
    getCourierPickupDetail: async () => {
      entered();
      await paused;
      return { ...task, shipmentId: id(4), parcels: [{ parcelId: id(5), scanId: null }],
        pickupAddress: { addressLine: 'Synthetic', locality: 'Ward', administrativeArea: 'Province' } };
    },
  })('test-access', () => {});
  const previous = sync();
  await started;
  clock.mockReturnValue(1800000002000);
  await expect(sync()).resolves.toMatchObject({ attempts: 2, outcome: { state: 'ACK', scanId: id(9) } });
  const sealed = dump();
  release();
  await expect(previous).rejects.toThrow('PICKUP_SYNC_SUPERSEDED');
  expect(read).toHaveBeenCalledTimes(2);
  expect(write).not.toHaveBeenCalled();
  expect(dump()).toBe(sealed);
  await pickupScanJournal.change(owner, rows => {
    expect(rows).toEqual([expect.objectContaining({ lookup, payload: null, attempts: 2,
      outcome: { state: 'ACK', scanId: id(9), recordedAt: receipt.recordedAt } })]);
  });
});

it('persists one sealed scan across instances and isolates accounts and origins', async () => {
  const results = await Promise.allSettled([save(), save()]);
  expect(results.filter(result => result.status === 'fulfilled')).toHaveLength(1);
  const queue = new PickupScanQueue(pickupScanJournal);
  const [row] = await queue.list(owner);
  expect(row.lookup.parcelId).toBe(id(5));
  expect(row).not.toHaveProperty('payload');
  for (const value of [owner.origin, owner.accountId, body.barcode, id(5), row.lookup.operationKey, 'Synthetic', ...mockKeys.values()])
    expect(dump()).not.toContain(value);
  await expect(queue.list({ ...owner, accountId: id(7) })).resolves.toEqual([]);
  await expect(queue.list({ ...owner, origin: 'https://other.example.test' })).resolves.toEqual([]);
  expect(mockKeys.size).toBe(3);
  await expect(queue.list(owner)).resolves.toEqual([row]);
});

it('rolls back a failed update and never replaces an inaccessible or tampered journal', async () => {
  await save();
  const before = dump();
  await expect(pickupScanJournal.change(owner, rows => { rows.pop(); throw new Error('interrupted'); }))
    .rejects.toThrow('interrupted');
  expect(dump()).toBe(before);
  const [name, secret] = [...mockKeys.entries()][0];
  mockKeys.clear();
  await expect(save()).rejects.toThrow('PICKUP_QUEUE_UNAVAILABLE');
  expect(mockKeys.size).toBe(0);
  expect(dump()).toBe(before);
  mockKeys.set(name, secret);
  mockDb.exec("UPDATE scans SET sealed=(CASE WHEN substr(sealed,1,1)='A' THEN 'B' ELSE 'A' END) || substr(sealed,2)");
  const damaged = dump();
  await expect(save()).rejects.toThrow();
  expect(dump()).toBe(damaged);
});

it('never treats a missing encrypted pickup row as an empty queue while its key survives', async () => {
  const { lookup } = await save();
  const original = mockDb.prepare('SELECT scope, sealed FROM scans').get() as { scope: string; sealed: string };
  const keys = [...mockKeys.entries()];
  mockDb.exec('DELETE FROM scans');
  const reopened = new PickupScanQueue(pickupScanJournal);
  await expect(reopened.list(owner)).rejects.toThrow('PICKUP_QUEUE_UNAVAILABLE');
  await expect(save()).rejects.toThrow('PICKUP_QUEUE_UNAVAILABLE');
  expect(dump()).toBe('[]');
  expect([...mockKeys.entries()]).toEqual(keys);
  mockDb.prepare('INSERT INTO scans(scope,sealed) VALUES (?,?)').run(original.scope, original.sealed);
  await expect(reopened.list(owner)).resolves.toMatchObject([{ lookup, attempts: 0, outcome: { state: 'PENDING_SYNC' } }]);
});

it('does not create an orphan key on a rejected first operation', async () => {
  await expect(pickupScanJournal.change(owner, () => { throw new Error('selection changed'); }))
    .rejects.toThrow('selection changed');
  expect(mockKeys.size).toBe(0);
  expect(dump()).toBe('[]');
  await expect(save()).resolves.toMatchObject({ attempts: 0, outcome: { state: 'PENDING_SYNC' } });
});

it('refuses a noncanonical encoding without rewriting the stored envelope', async () => {
  await save();
  mockDb.exec("UPDATE scans SET sealed=sealed || '===='");
  const malformed = dump();
  await expect(new PickupScanQueue(pickupScanJournal).list(owner)).rejects.toThrow('PICKUP_QUEUE_UNAVAILABLE');
  expect(dump()).toBe(malformed);
});
