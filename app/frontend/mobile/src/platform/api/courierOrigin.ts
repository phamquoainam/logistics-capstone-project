/** Trusted configuration only. An origin is never inferred from a token or response. */
export function courierOrigin(value: string): string {
  const url = new URL(value);
  if (value !== value.trim() || value.length > 200 || url.protocol !== 'https:' || url.username || url.password
    || url.pathname !== '/' || url.search || url.hash) throw new Error('COURIER_ENDPOINT_INVALID');
  return url.origin;
}
