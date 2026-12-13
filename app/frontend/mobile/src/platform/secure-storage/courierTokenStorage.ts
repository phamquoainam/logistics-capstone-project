import * as SecureStore from 'expo-secure-store';
import { courierOrigin } from '../api/courierOrigin';

export interface CourierRefreshTokenStore {
  readonly origin?: string;
  getRefreshToken(): Promise<string | null>;
  setRefreshToken(token: string): Promise<void>;
  clearRefreshToken(expected?: string | null): Promise<void>;
}

/**
 * OS Keychain / Keystore backed storage for the opaque refresh token.
 * Fails closed when native SecureStore is unavailable; never falls back to plaintext.
 */
export class ExpoSecureTokenStore implements CourierRefreshTokenStore {
  readonly origin?: string;
  private readonly key?: string;
  constructor(origin?: string) {
    this.origin = origin === undefined ? undefined : courierOrigin(origin);
    // SecureStore keys allow alphanumerics, dots, hyphens and underscores.
    // Lossless hex is deterministic and does not depend on asynchronous crypto.
    this.key = this.origin === undefined ? undefined : 'argopost.courier.refresh.v2.'+
      Array.from(this.origin,part=>part.charCodeAt(0).toString(16).padStart(4,'0')).join('');
  }
  private static readonly queues = new Map<string,Promise<void>>();
  private ordered<T>(work:()=>Promise<T>): Promise<T> {
    if(!this.key) return work();
    const key=this.key, previous=ExpoSecureTokenStore.queues.get(key)??Promise.resolve();
    const result=previous.then(work), tail=result.then(()=>undefined,()=>undefined);
    ExpoSecureTokenStore.queues.set(key,tail);
    void tail.then(()=>{if(ExpoSecureTokenStore.queues.get(key)===tail) ExpoSecureTokenStore.queues.delete(key);});
    return result;
  }
  getRefreshToken(): Promise<string|null> {return this.ordered(()=>this.read());}
  setRefreshToken(token:string): Promise<void> {return this.ordered(()=>this.write(token));}
  clearRefreshToken(expected?: string | null): Promise<void> {return this.ordered(()=>this.remove(expected));}
  private async read(requireAvailable = false): Promise<string | null> {
    if (!this.key) return null;
    const available = await SecureStore.isAvailableAsync();
    if (!available) {
      if (requireAvailable) throw new Error('SECURE_STORAGE_UNAVAILABLE');
      return null;
    }
    const raw = await SecureStore.getItemAsync(this.key);
    if (raw === null) return null;
    try {
      const value: unknown = JSON.parse(raw);
      if (!value || typeof value !== 'object' || Array.isArray(value)) return null;
      const row = value as Record<string,unknown>;
      return Object.keys(row).length === 4 && row.version === 2 && row.origin === this.origin && row.audience === 'COURIER'
        && typeof row.refreshToken === 'string' && /^[A-Za-z0-9_-]{43}$/.test(row.refreshToken) ? row.refreshToken : null;
    } catch { return null; }
  }

  private async write(token: string): Promise<void> {
    if (!this.key || !/^[A-Za-z0-9_-]{43}$/.test(token)) throw new Error('COURIER_CREDENTIAL_SCOPE_REQUIRED');
    const available = await SecureStore.isAvailableAsync();
    if (!available) {
      throw new Error('SECURE_STORAGE_UNAVAILABLE');
    }
    await SecureStore.setItemAsync(this.key, JSON.stringify({version:2,origin:this.origin,audience:'COURIER',refreshToken:token}), {
      keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
    });
  }

  private async remove(expected?: string | null): Promise<void> {
    if (!this.key) return;
    // Unknown or mismatched material is not ours to migrate or erase.
    const stored = await this.read(true);
    if (stored === null) return;
    // A different manager may have signed in on the same origin since the logout read.
    if (expected !== undefined && stored !== expected) throw new Error('SECURE_STORAGE_CHANGED');
    await SecureStore.deleteItemAsync(this.key);
  }
}
