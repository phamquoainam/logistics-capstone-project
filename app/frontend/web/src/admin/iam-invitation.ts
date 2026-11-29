let proof: string | undefined;
const uuid = '[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}';
function valid(value: string) {
  if (!new RegExp('^v1\\.' + uuid + '\\.[A-Za-z0-9_-]{43}$').test(value) || value.slice(3, 39) === '00000000-0000-0000-0000-000000000000') return false;
  const token = value.slice(40);
  try { const decoded = atob(token.replace(/-/g, '+').replace(/_/g, '/') + '='); return decoded.length === 32 && btoa(decoded).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '') === token; } catch { return false; }
}
/** Entry capture runs synchronously before any SYSTEM restoration or network call. */
export function captureIamInvitation(location: Pick<Location, 'pathname' | 'search' | 'hash'>, history: Pick<History, 'replaceState'>) {
  if (location.pathname !== '/admin/iam/activate') return;
  const hash = location.hash, query = location.search;
  history.replaceState(null, '', '/admin/iam/activate'); proof = undefined;
  if (query) return;
  const values = new URLSearchParams(hash.replace(/^#/, '')), token = values.get('token');
  if ([...values.keys()].length === 1 && values.getAll('token').length === 1 && token && valid(token)) proof = token;
}
export const clearIamInvitation = () => { proof = undefined; };
export const hasIamInvitation = () => proof !== undefined;
export class IamInvitationError extends Error { constructor(readonly code: string) { super(code); this.name = 'IamInvitationError'; } }
export async function acceptIamInvitation(password: string, key: string, send: typeof fetch = fetch, protocol = location.protocol) {
  if (protocol !== 'https:' || !proof) throw new IamInvitationError('INVITATION_UNAVAILABLE');
  if ([...password].length < 15 || new TextEncoder().encode(password).length > 72 || /[\uD800-\uDFFF]/u.test(password)) throw new IamInvitationError('PASSWORD_INVALID');
  if (!new RegExp('^' + uuid + '$').test(key) || key === '00000000-0000-0000-0000-000000000000') throw new IamInvitationError('INVITATION_UNAVAILABLE');
  const token = proof;
  const options: RequestInit = { credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer' };
  let csrf: string;
  try {
    const response = await send('/api/v1/auth/csrf', { ...options, method: 'GET', signal: AbortSignal.timeout(15000) });
    if (response.status !== 200 || !response.headers.get('Content-Type')?.startsWith('application/json') || response.headers.get('Cache-Control') !== 'no-store') throw Error();
    const text = await response.text(); if (text.length > 8192) throw Error();
    const value: unknown = JSON.parse(text);
    if (!value || typeof value !== 'object' || Object.keys(value).length !== 1 || !('csrfToken' in value) || typeof value.csrfToken !== 'string' || value.csrfToken.length < 16 || value.csrfToken.length > 4096) throw Error();
    csrf = value.csrfToken;
  } catch { throw new IamInvitationError('NETWORK_UNAVAILABLE'); }
  if (proof !== token) throw new IamInvitationError('INVITATION_UNAVAILABLE');
  let response: Response;
  try { response = await send('/api/v1/auth/invitations/accept', { ...options, method: 'POST', signal: AbortSignal.timeout(15000), headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': csrf, 'Idempotency-Key': key }, body: JSON.stringify({ token, password }) }); }
  catch { throw new IamInvitationError('OUTCOME_UNKNOWN'); }
  if (proof !== token) throw new IamInvitationError('INVITATION_UNAVAILABLE');
  if (response.status >= 500) throw new IamInvitationError('OUTCOME_UNKNOWN');
  if (response.status !== 204) {
    let code = response.status === 429 ? 'RATE_LIMITED' : response.status === 409 ? 'IDEMPOTENCY_CONFLICT' : response.status === 400 ? 'TOKEN_INVALID_OR_EXPIRED' : 'ACCESS_DENIED';
    if (response.status === 400) { try { const text = await response.text(); if (text.length < 8192 && (JSON.parse(text) as { code?: string }).code === 'VALIDATION_FAILED') code = 'PASSWORD_INVALID'; } catch { /* Discard diagnostics. */ } }
    throw new IamInvitationError(code);
  }
  try { if (await response.text() !== '' || response.headers.get('Cache-Control') !== 'no-store') throw Error(); } catch { throw new IamInvitationError('OUTCOME_UNKNOWN'); }
  if (proof !== token) throw new IamInvitationError('INVITATION_UNAVAILABLE');
  clearIamInvitation();
}
