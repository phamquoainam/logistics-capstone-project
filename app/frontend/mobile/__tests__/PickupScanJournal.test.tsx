import { pickupScanJournal } from '../src/platform/secure-storage/pickupScanJournal';
import { PickupScanQueue } from '../src/features/pickup/pickupScanQueue';
import { CourierApiError } from '../src/platform/api/courierNativeApi';
import type { PickupSelection } from '../src/features/pickup/courierPickup';

// Execute the production SQL and AES-GCM round-trip on Node. Expo bindings and
// the platform keystore still require separate Android acceptance.
const mockSqlite = process.getBuiltinModule('node:sqlite') as typeof import('node:sqlite');
const mockDb = new mockSqlite.DatabaseSync(':memory:');
const mockKeys = new Map<string, string>();
jest.mock('expo-sqlite', () => ({
  openDatabaseAsync: async () => ({
    execAsync: (sql: string) => mockDb.exec(sql),
    closeAsync: async () => {},
    withExclusiveTransactionAsync: async (task: (tx: unknown) => Promise<void>) => {
      mockDb.exec('BEGIN');
      try {
        await task({
          runAsync: (sql: string, ...values: string[]) => mockDb.prepare(sql).run(...values),
          getFirstAsync: (sql: string, ...values: string[]) => mockDb.prepare(sql).get(...values),
        });
        mockDb.exec('COMMIT');
      } catch (error) { mockDb.exec('ROLLBACK'); throw error; }
    },
  }),
}));
jest.mock('expo-secure-store', () => ({
  isAvailableAsync: async () => true,
  getItemAsync: async (name: string) => mockKeys.get(name) ?? null,
  setItemAsync: async (name: string, key: string) => { mockKeys.set(name, key); },
  WHEN_UNLOCKED_THIS_DEVICE_ONLY: 'device',
}));
jest.mock('expo-crypto', () => {
  const crypto = jest.requireActual<typeof import('node:crypto')>('node:crypto');
  return {
    randomUUID: crypto.randomUUID,
    CryptoDigestAlgorithm: { SHA256: 'sha256' },
    digestStringAsync: async (algorithm: string, text: string) => crypto.createHash(algorithm).update(text).digest('hex'),
    AESKeySize: { AES256: 256 },
    AESEncryptionKey: {
      generate: async (bits: number) => ({ encoded: async () => crypto.randomBytes(bits / 8).toString('base64') }),
      import: async (encoded: string) => Buffer.from(encoded, 'base64'),
    },
    // expo-crypto 57 Android passes this argument to a Kotlin ByteArray.
    AESSealedData: { fromCombined: (value: Uint8Array) => {
      if (!(value instanceof Uint8Array)) throw new TypeError('Android requires Uint8Array');
      return Buffer.from(value);
    } },
    aesEncryptAsync: async (value: Uint8Array, key: Buffer, options: { additionalData: Uint8Array }) => {
      const nonce = crypto.randomBytes(12);
      const cipher = crypto.createCipheriv('aes-256-gcm', key, nonce);
      cipher.setAAD(options.additionalData);
      const sealed = Buffer.concat([nonce, cipher.update(value), cipher.final(), cipher.getAuthTag()]);
      return { combined: async () => sealed.toString('base64') };
    },
    aesDecryptAsync: async (value: Buffer, key: Buffer, options: { additionalData: Uint8Array }) => {
      const decipher = crypto.createDecipheriv('aes-256-gcm', key, value.subarray(0, 12));
      decipher.setAAD(options.additionalData);
      decipher.setAuthTag(value.subarray(-16));
      return Buffer.concat([decipher.update(value.subarray(12, -16)), decipher.final()]);
    },
  };
});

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

it('refuses a noncanonical encoding without rewriting the stored envelope', async () => {
  await save();
  mockDb.exec("UPDATE scans SET sealed=sealed || '===='");
  const malformed = dump();
  await expect(new PickupScanQueue(pickupScanJournal).list(owner)).rejects.toThrow('PICKUP_QUEUE_UNAVAILABLE');
  expect(dump()).toBe(malformed);
});
