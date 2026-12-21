import type { CourierAuthSessionManager } from '../../src/features/auth/courierAuthSession';

// DEC-18, TEST only. No coordinates, sensor, persistence or wire contract.
// The fixture driver rechecks every foreground, task, permission and route change.
type Sample = Readonly<{ source: 'TEST'; recordedAt: number; accuracy: number }>;

export function syntheticLocationSession(auth: CourierAuthSessionManager, courier: string,
  foreground: () => boolean, routeCurrent: () => boolean) {
  let session: (() => void) | undefined;
  let last: { recordedAt: number; receivedAt: number } | undefined;

  let visible = false;
  function stop() { session = undefined; visible = false; }

  function recheck() {
    if (!session) return false;
    try {
      session();
      if (foreground() && routeCurrent()) return true;
    } catch { /* A lost session or unavailable source ends sharing. */ }
    stop();
    return false;
  }

  function optIn() {
    stop();
    const current = auth.captureCurrentSession(courier);
    session = current;
    if (!recheck()) return null;
    // Bind a late callback to the original opt-in, including after re-login.
    return ({ source, recordedAt, accuracy }: Sample, receivedAt: number) => {
      if (current !== session || !recheck()) return false;
      if (source !== 'TEST' || !Number.isFinite(accuracy) || accuracy < 0 || accuracy > 50
        || !Number.isSafeInteger(receivedAt) || !Number.isSafeInteger(recordedAt)
        || recordedAt < 0 || recordedAt > receivedAt
        || (last && (recordedAt - last.recordedAt < 15_000 || receivedAt - last.receivedAt < 15_000))) return false;
      last = { recordedAt, receivedAt };
      visible = true;
      return true;
    };
  }

  return { optIn, stop, recheck, freshness(now: number) {
    if (!recheck()) return 'OFF';
    if (!visible || !last) return 'EMPTY';
    if (!Number.isSafeInteger(now) || now < last.receivedAt || now - last.recordedAt > 60_000) return 'STALE';
    return 'CURRENT';
  } };
}
