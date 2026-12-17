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

export { mockDb, mockKeys };
