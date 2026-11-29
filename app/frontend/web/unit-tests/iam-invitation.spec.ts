import { test, expect } from '@playwright/test';
import { acceptIamInvitation, captureIamInvitation, clearIamInvitation, hasIamInvitation } from '../src/admin/iam-invitation';
const id = '10000000-0000-4000-8000-000000000001', key = '20000000-0000-4000-8000-000000000001', envelope = 'v1.' + id + '.' + 'A'.repeat(43);
const password = 'Synthetic-only-password-2026';
function capture(hash = '#token=' + envelope, search = '') { const paths: unknown[] = []; captureIamInvitation({ pathname: '/admin/iam/activate', hash, search }, { replaceState: (...args) => paths.push(args) }); return paths; }
test.afterEach(clearIamInvitation);
test('fragment capture scrubs first and accepts only canonical ordinary IAM envelope', () => {
  expect(capture()).toEqual([[null, '', '/admin/iam/activate']]); expect(hasIamInvitation()).toBe(true);
  for (const [hash, search] of [['#token=' + 'A'.repeat(43), ''], ['#token=' + envelope + '&proofId=' + id, ''], ['#token=' + envelope + '&token=' + envelope, ''], ['#token=' + envelope, '?token=forbidden'], ['#token=' + envelope.slice(0, -1) + 'B', '']]) { capture(hash, search); expect(hasIamInvitation()).toBe(false); }
});
test('ordinary activation sends only token/password and no bearer, proofId or session restore', async () => {
  capture(); const calls: { path: string; init?: RequestInit }[] = [];
  await acceptIamInvitation(password, key, async (url, init) => { calls.push({ path: String(url), init }); return String(url).endsWith('/csrf') ? Response.json({ csrfToken: 'synthetic-csrf-challenge' }, { headers: { 'Cache-Control': 'no-store' } }) : new Response(null, { status: 204, headers: { 'Cache-Control': 'no-store' } }); }, 'https:');
  expect(calls.map(call => call.path)).toEqual(['/api/v1/auth/csrf', '/api/v1/auth/invitations/accept']); expect(JSON.parse(calls[1].init!.body as string)).toEqual({ token: envelope, password }); expect(calls[1].init).toMatchObject({ credentials: 'same-origin', redirect: 'error', referrerPolicy: 'no-referrer', headers: { 'Idempotency-Key': key } }); expect(hasIamInvitation()).toBe(false);
});
test('byte/surrogate password validation occurs before any request', async () => {
  capture(); let calls = 0; const send: typeof fetch = async () => { calls++; throw Error(); };
  for (const value of ['too-short', '漢'.repeat(25), 'valid-long-prefix\ud800']) await expect(acceptIamInvitation(value, key, send, 'https:')).rejects.toMatchObject({ code: 'PASSWORD_INVALID' }); expect(calls).toBe(0);
});
test('lost POST preserves proof for explicit same-key retry', async () => {
  capture(); let posts = 0; const bodies: unknown[] = [];
  const send: typeof fetch = async (url, init) => { if (String(url).endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-csrf-challenge' }, { headers: { 'Cache-Control': 'no-store' } }); bodies.push([init?.body, init?.headers]); if (++posts === 1) throw Error('lost'); return new Response(null, { status: 204, headers: { 'Cache-Control': 'no-store' } }); };
  await expect(acceptIamInvitation(password, key, send, 'https:')).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' }); expect(posts).toBe(1); expect(hasIamInvitation()).toBe(true); await acceptIamInvitation(password, key, send, 'https:'); expect(bodies[0]).toEqual(bodies[1]);
});
