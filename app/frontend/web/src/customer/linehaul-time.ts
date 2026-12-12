export function isLinehaulInstant(value: unknown): value is string {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$/.test(value)) return false;
  const millis = Date.parse(value);
  return Number.isFinite(millis) && new Date(millis).toISOString().slice(0, 19) === value.slice(0, 19);
}

// Java Instant and PostgreSQL retain fractions below a millisecond. Only use
// Date for whole UTC seconds so the server's strict deadline comparison survives.
export const nanosPerSecond = 1_000_000_000n;
export function instantNanos(stamped: string): bigint {
  const seconds = Date.parse(stamped.slice(0, 19) + 'Z') / 1000;
  const fraction = stamped.slice(20, -1).padEnd(9, '0');
  return BigInt(seconds) * nanosPerSecond + BigInt(fraction);
}
