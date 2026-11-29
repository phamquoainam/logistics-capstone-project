import { test, expect } from '@playwright/test';
import { createAdminSession } from '../src/admin/session';
import { maskIdentityEmail, parseIdentityAccount, parseIdentityPage, parseIdentityRoles, parseIdentityScopes } from '../src/admin/identity-data';

const actor = '10000000-0000-4000-8000-000000000001', target = '10000000-0000-4000-8000-000000000002', realm = '20000000-0000-4000-8000-000000000001', key = '30000000-0000-4000-8000-000000000001';
const now = Date.parse('2026-11-25T00:00:00Z');
const account = (id = actor) => ({ id, username: 'synthetic-iam', displayName: 'Nhân sự thử nghiệm', email: 'synthetic@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role: 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] });
const privateJson = (value: unknown, etag?: string) => Response.json(value, { headers: { 'Cache-Control': 'no-store', ...(etag ? { ETag: etag } : {}) } });
const provisionInput = { username: 'synthetic.new', displayName: 'Synthetic new IAM', email: 'new@example.invalid', grants: [{ role: 'IDENTITY_MANAGEMENT', scopeType: 'IDENTITY', scopeId: realm }] };
function fixture(options: { current?: () => unknown; handle?: (url: string, init: RequestInit) => Response | Promise<Response> } = {}) {
  const calls: { path: string; init: RequestInit }[] = []; let time = now;
  const client = createAdminSession({ protocol: () => 'https:', now: () => time, lock: work => work(), fetch: async (url, init = {}) => {
    const path = String(url); calls.push({ path, init });
    if (path.endsWith('/csrf')) return privateJson({ csrfToken: 'synthetic-csrf-challenge-123456' });
    if (path.endsWith('/me')) return privateJson(options.current?.() ?? account());
    if (path.endsWith('/logout')) return new Response(null, { status: 204 });
    if (path.startsWith('/api/v1/auth/')) return privateJson({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(time + 28800000).toISOString(), user: options.current?.() ?? account() });
    return options.handle?.(path, init) ?? privateJson(account(target), '"v1"');
  } });
  return { client, calls, advance: () => { time += 880000; } };
}
test('IAM projection preserves exact identity/version and only the existing scope', () => {
  expect(parseIdentityAccount(account(target), target, realm)).toEqual(account(target));
  expect(parseIdentityPage({ items: [account(target)], nextCursor: null }, realm).items).toHaveLength(1);
  expect(parseIdentityRoles({ items: [{ code: 'IDENTITY_MANAGEMENT', description: 'Registered Identity Realm account management' }] })).toHaveLength(1);
  expect(parseIdentityScopes({ items: [{ id: realm, type: 'IDENTITY', displayName: 'SYSTEM' }] })).toHaveLength(1);
  expect(maskIdentityEmail('synthetic@example.invalid')).toBe('s•••@example.invalid');
});
test('provision uses explicit input and validates 201 Location/ETag before exposing an account', async () => {
  const pending = { ...account(target), ...provisionInput, status: 'PENDING_ACTIVATION', emailVerified: false };
  const f = fixture({ handle: () => Response.json(pending, { status: 201, headers: { 'Cache-Control': 'no-store', ETag: '"v1"', Location: '/api/v1/admin/users/' + target } }) });
  await f.client.login('synthetic-iam', 'synthetic-password'); expect(await f.client.identityProvision(provisionInput, key, value => parseIdentityAccount(value, target, realm))).toEqual(pending);
  const sent = f.calls.at(-1)!; expect(sent.path).toBe('/api/v1/admin/users'); expect(sent.init.headers).toMatchObject({ 'Idempotency-Key': key }); expect(sent.init.headers).not.toHaveProperty('If-Match'); expect(JSON.parse(String(sent.init.body))).toEqual(provisionInput);
});
test('provision refuses cross-realm grants and treats malformed or lost creation as uncertain', async () => {
  let writes = 0; const f = fixture({ handle: () => { writes++; return Response.json({ ...account(target), ...provisionInput }, { status: 201, headers: { 'Cache-Control': 'no-store', ETag: '"v1"', Location: '/api/v1/admin/users/' + actor } }); } });
  await f.client.login('synthetic-iam', 'synthetic-password'); await expect(f.client.identityProvision({ ...provisionInput, grants: [{ ...provisionInput.grants[0], scopeId: actor }] }, key, value => value)).rejects.toMatchObject({ code: 'ACCESS_DENIED' }); expect(writes).toBe(0);
  await expect(f.client.identityProvision(provisionInput, key, value => value)).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' }); expect(writes).toBe(1);
});
test('resend accepts only the generic 202 response and keeps target version/key on lost outcome', async () => {
  let writes = 0; const f = fixture({ handle: () => { if (++writes === 1) throw Error('lost'); return Response.json({ message: 'If eligible, instructions will be sent.' }, { status: 202, headers: { 'Cache-Control': 'no-store' } }); } });
  await f.client.login('synthetic-iam', 'synthetic-password'); await expect(f.client.identityResend(target, 1, key, 'Synthetic resend')).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' }); expect(writes).toBe(1);
  await f.client.identityResend(target, 1, key, 'Synthetic resend'); const commands = f.calls.filter(call => call.path.endsWith('/invitation')); expect(commands).toHaveLength(2); expect(commands[0].init.body).toBe(commands[1].init.body); expect(commands[0].init.headers).toEqual(commands[1].init.headers);
});
test('unknown fields, foreign accounts/realms, duplicate grants and invalid states fail closed', () => {
  for (const value of [{ ...account(target), secret: 'must-not-leak' }, { ...account(target), status: 'DELETED' }, { ...account(target), version: 0 }, { ...account(target), emailVerified: false }, { ...account(target), grants: [...account().grants, ...account().grants] }, { ...account(target), grants: [{ role: 'ADMIN_DASHBOARD_READ', scopeType: 'IDENTITY', scopeId: realm }] }]) expect(() => parseIdentityAccount(value, target, realm)).toThrow('RESPONSE_INVALID');
  expect(() => parseIdentityAccount(account(target), actor, realm)).toThrow();
  expect(() => parseIdentityAccount(account(target), target, actor)).toThrow();
  for (const value of [{ items: [account(target), account(target)], nextCursor: null }, { items: [], nextCursor: 'cursor' }, { items: [], nextCursor: '../other' }, { items: Array.from({ length: 26 }, () => account(target)), nextCursor: null }]) expect(() => parseIdentityPage(value, realm)).toThrow();
  expect(() => parseIdentityRoles({ items: [{ code: 'SUPER_ADMIN', description: 'invented' }] })).toThrow();
  expect(() => parseIdentityScopes({ items: [{ id: realm, type: 'MERCHANT', displayName: 'foreign' }] })).toThrow();
});
test('exact IAM reads use the existing bearer, private response and opaque server cursor', async () => {
  const f = fixture({ handle: path => privateJson(path.startsWith('/api/v1/admin/users?') ? { items: [account(target)], nextCursor: null } : account(target), '"v1"') });
  await f.client.login('synthetic-iam', 'synthetic-password'); expect(f.client.hasIdentityManagement()).toBe(true);
  await f.client.identityRead('users', value => parseIdentityPage(value, realm), undefined, 'opaque_server_cursor');
  expect(f.calls.at(-1)?.path).toBe('/api/v1/admin/users?limit=25&cursor=opaque_server_cursor');
  await f.client.identityRead('user', value => parseIdentityAccount(value, target, realm), target);
  expect(f.calls.at(-1)?.init).toMatchObject({ method: 'GET', credentials: 'same-origin', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer', headers: { Authorization: 'Bearer ' + 'a'.repeat(128) } });
  expect(f.calls.some(call => call.path.includes('/dashboard'))).toBe(false);
  expect(JSON.stringify(f.client.getSnapshot())).not.toContain('accessToken');
});
test('Dashboard READ never grants IAM and authority is rechecked after refresh', async () => {
  let downgraded = true;
  const f = fixture({ current: () => downgraded ? { ...account(), grants: [{ role: 'ADMIN_DASHBOARD_READ', scopeType: 'IDENTITY', scopeId: realm }] } : account() });
  await f.client.login('synthetic-admin', 'synthetic-password'); expect(f.client.hasIdentityManagement()).toBe(false);
  await expect(f.client.identityRead('users', value => value)).rejects.toMatchObject({ code: 'ACCESS_DENIED' });
  expect(f.calls.filter(call => call.path.startsWith('/api/v1/admin/'))).toHaveLength(0);
  downgraded = false; await f.client.login('synthetic-iam', 'synthetic-password'); downgraded = true; f.advance();
  await expect(f.client.identityWrite('disable', target, 1, key, 'Synthetic reason', value => value)).rejects.toMatchObject({ code: 'ACCESS_DENIED' });
  expect(f.calls.filter(call => call.path.endsWith('/disable'))).toHaveLength(0);
});
test('invalid routes, self-management and input fail before a privileged request', async () => {
  const f = fixture(); await f.client.login('synthetic-iam', 'synthetic-password');
  await expect(f.client.identityRead('user', value => value, '../other')).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  await expect(f.client.identityRead('roles', value => value, undefined, 'cursor')).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  await expect(f.client.identityWrite('disable', actor, 1, key, 'Synthetic reason', value => value)).rejects.toMatchObject({ code: 'SELF_MANAGEMENT_FORBIDDEN' });
  await expect(f.client.identityWrite('disable', target, 0, key, 'Synthetic reason', value => value)).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  await expect(f.client.identityWrite('disable', target, 1, key, ' ', value => value)).rejects.toMatchObject({ code: 'VALIDATION_FAILED' });
  expect(f.calls.filter(call => call.path.startsWith('/api/v1/admin/'))).toHaveLength(0);
});
test('lost mutation response never retries automatically; explicit retry retains body key and version', async () => {
  let writes = 0; const f = fixture({ handle: () => { if (++writes === 1) throw Error('lost response'); return privateJson({ ...account(target), status: 'DISABLED', version: 2 }, '"v2"'); } });
  await f.client.login('synthetic-iam', 'synthetic-password');
  const command = () => f.client.identityWrite('disable', target, 1, key, 'Synthetic reason', value => parseIdentityAccount(value, target, realm));
  await expect(command()).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' }); expect(writes).toBe(1);
  expect((await command()).status).toBe('DISABLED');
  const sent = f.calls.filter(call => call.path.endsWith('/disable')); expect(sent).toHaveLength(2);
  expect(sent[0].init.body).toBe(sent[1].init.body); expect(sent[0].init.headers).toEqual(sent[1].init.headers);
  expect(sent[0].init.headers).toMatchObject({ 'Idempotency-Key': key, 'If-Match': '"v1"' });
});
test('ETag mismatch, response tampering and ambiguous server failure never claim command success', async () => {
  for (const reply of [() => privateJson(account(target), '"v9"'), () => privateJson({ ...account(actor), version: 2 }, '"v2"'), () => new Response('unavailable', { status: 503 }), () => privateJson({ ...account(target), version: 2, secret: 'must not display' }, '"v2"')]) {
    const f = fixture({ handle: reply }); await f.client.login('synthetic-iam', 'synthetic-password');
    await expect(f.client.identityWrite('disable', target, 1, key, 'Synthetic reason', value => parseIdentityAccount(value, target, realm))).rejects.toMatchObject({ code: 'OUTCOME_UNKNOWN' });
  }
});
test('definite policy errors preserve safe codes; revocation clears in-memory admission', async () => {
  for (const [status, code] of [[409, 'LAST_ADMIN_PROTECTED'], [412, 'PRECONDITION_STALE'], [403, 'SELF_MANAGEMENT_FORBIDDEN']] as const) {
    const f = fixture({ handle: () => Response.json({ code, message: 'private diagnostic' }, { status }) }); await f.client.login('synthetic-iam', 'synthetic-password');
    await expect(f.client.identityWrite('disable', target, 1, key, 'Synthetic reason', value => value)).rejects.toMatchObject({ code });
    expect(JSON.stringify(f.client.getSnapshot())).not.toContain('private diagnostic');
  }
  const f = fixture({ handle: () => new Response(null, { status: 401 }) }); await f.client.login('synthetic-iam', 'synthetic-password');
  await expect(f.client.identityRead('roles', value => value)).rejects.toMatchObject({ code: 'SESSION_INVALID' });
  expect(f.client.getSnapshot().status).toBe('guest'); expect(f.client.hasIdentityManagement()).toBe(false);
});
test('discarding authority during response-body transfer cannot publish a private late result', async () => {
  let startBody!: () => void;
  const bodyStarted = new Promise<void>(resolve => { startBody = resolve; });
  let release!: () => void;
  const body = new ReadableStream({ start(controller) { release = () => { controller.enqueue(new TextEncoder().encode(JSON.stringify(account(target)))); controller.close(); }; } });
  const f = fixture({ handle: () => { startBody(); return new Response(body, { headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store', ETag: '"v1"' } }); } });
  await f.client.login('synthetic-iam', 'synthetic-password');
  const result = f.client.identityRead('user', value => parseIdentityAccount(value, target, realm), target);
  await bodyStarted; f.client.discard(); release();
  await expect(result).rejects.toMatchObject({ code: 'SESSION_INVALID' });
  expect(f.client.getSnapshot().subject).toBeNull();
});
