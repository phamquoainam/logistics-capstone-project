import * as SecureStore from 'expo-secure-store';

const REFRESH_TOKEN_KEY = 'argopost.courier.refresh_token';

export interface CourierRefreshTokenStore {
  getRefreshToken(): Promise<string | null>;
  setRefreshToken(token: string): Promise<void>;
  clearRefreshToken(): Promise<void>;
}

/**
 * OS Keychain / Keystore backed storage for the opaque refresh token.
 * Fails closed when native SecureStore is unavailable; never falls back to plaintext.
 */
export class ExpoSecureTokenStore implements CourierRefreshTokenStore {
  async getRefreshToken(): Promise<string | null> {
    const available = await SecureStore.isAvailableAsync();
    if (!available) {
      return null;
    }
    return SecureStore.getItemAsync(REFRESH_TOKEN_KEY);
  }

  async setRefreshToken(token: string): Promise<void> {
    const available = await SecureStore.isAvailableAsync();
    if (!available) {
      throw new Error('SECURE_STORAGE_UNAVAILABLE');
    }
    await SecureStore.setItemAsync(REFRESH_TOKEN_KEY, token, {
      keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
    });
  }

  async clearRefreshToken(): Promise<void> {
    const available = await SecureStore.isAvailableAsync();
    if (!available) {
      return;
    }
    await SecureStore.deleteItemAsync(REFRESH_TOKEN_KEY);
  }
}
