import { CustomerApiError } from './client';

// Keep independent read failures for the receipt view, but never wait for a
// stalled sibling once the server has withdrawn the session or site scope.
async function read<T>(request: Promise<T>): Promise<PromiseSettledResult<T>> {
  try {
    return { status: 'fulfilled', value: await request };
  } catch (reason) {
    if (reason instanceof CustomerApiError && (reason.status === 401 || reason.status === 403)) throw reason;
    return { status: 'rejected', reason };
  }
}

export function refreshLinehaul<T, P>(detail: Promise<T>, list: Promise<P>) {
  return Promise.all([read(detail), read(list)]);
}

// Unlike the linehaul receipt view, these screens need the entire set. A
// temporary failure must not hide a later denial from a sibling read.
export async function readTogether<T extends readonly Promise<unknown>[]>(requests: readonly [...T]) {
  await Promise.all(requests.map(read));
  // Unwrap the same, now settled promises as a typed tuple. No new requests.
  return Promise.all(requests);
}
