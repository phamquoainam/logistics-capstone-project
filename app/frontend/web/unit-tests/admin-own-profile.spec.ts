import { test, expect } from '@playwright/test';
import { createAdminSession } from '../src/admin/session';
const actor = '10000000-0000-4000-8000-000000000001', realm = '20000000-0000-4000-8000-000000000001', time = Date.parse('2026-11-27T01:00:00Z');
const me = (role = 'IDENTITY_MANAGEMENT') => ({ id: actor, username: 'synthetic.iam', displayName: 'Synthetic IAM', email: 'private-local@example.invalid', status: 'ACTIVE', version: 1, emailVerified: true, grants: [{ role, scopeType: 'IDENTITY', scopeId: realm }] });
function fixture(role = 'IDENTITY_MANAGEMENT') {
  let current: unknown = me(role), failure = 0, pending: Promise<Response> | undefined; const paths: string[] = [];
  const client = createAdminSession({ protocol: () => 'https:', now: () => time, lock: work => work(), fetch: async (url, init) => {
    const path = String(url); paths.push(path); expect(init?.cache).toBe('no-store');
    if (path.endsWith('/csrf')) return Response.json({ csrfToken: 'synthetic-own-profile-csrf-challenge' });
    if (path.endsWith('/me')) return pending ?? Response.json(failure ? { code: 'private-error' } : current, { status: failure || 200 });
    if (path.endsWith('/logout')) return new Response(null, { status: 204 });
    return Response.json({ accessToken: 'a'.repeat(128), tokenType: 'Bearer', expiresIn: 900, sessionExpiresAt: new Date(time + 28800000).toISOString(), user: current });
  } });
  return { client, paths, current: (value: unknown) => { current = value; }, fail: (value: number) => { failure = value; }, pending: (value: Promise<Response>) => { pending = value; } };
}
test('self profile uses only existing me for IAM and Dashboard identities and exposes masked immutable fields', async () => {
  for (const role of ['IDENTITY_MANAGEMENT', 'ADMIN_DASHBOARD_READ']) {
    const f = fixture(role); await f.client.login('synthetic.iam', 'synthetic-password'); f.paths.length = 0;
    const profile = await f.client.ownProfile(); expect(f.paths).toEqual(['/api/v1/auth/me']);
    expect(profile.grants).toEqual([{ role, scopeType: 'IDENTITY', scopeId: realm }]);
    expect(profile.emailMasked).toBe('p•••@example.invalid'); expect(JSON.stringify(profile)).not.toContain('private-local');
    expect(Object.isFrozen(profile) && Object.isFrozen(profile.grants) && Object.isFrozen(profile.grants[0])).toBe(true);
    expect(Object.keys(profile).sort()).toEqual(['displayName', 'emailMasked', 'grants', 'id', 'username']);
  }
});
test('foreign subject or changed current grants cannot publish own account details', async () => {
  for (const value of [{ ...me(), id: realm }, { ...me('ADMIN_DASHBOARD_READ'), version: 2 }]) {
    const f = fixture(); await f.client.login('synthetic.iam', 'synthetic-password'); f.current(value);
    await expect(f.client.ownProfile()).rejects.toMatchObject({ code: 'SESSION_INVALID' }); expect(f.client.getSnapshot().status).toBe('guest');
  }
});
test('unknown private fields and source failure never become a successful profile; expiry clears the session', async () => {
  const f = fixture(); await f.client.login('synthetic.iam', 'synthetic-password'); f.current({ ...me(), secret: 'hidden-value' });
  await expect(f.client.ownProfile()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' }); f.fail(503);
  await expect(f.client.ownProfile()).rejects.toMatchObject({ code: 'SERVICE_UNAVAILABLE' }); expect(f.client.getSnapshot().status).toBe('authenticated'); f.fail(401);
  await expect(f.client.ownProfile()).rejects.toMatchObject({ code: 'SESSION_INVALID' }); expect(f.client.getSnapshot().status).toBe('guest');
});
test('a delayed me body after session discard cannot repopulate the account', async () => {
  const f = fixture(); await f.client.login('synthetic.iam', 'synthetic-password');
  let release!: (response: Response) => void, started!: () => void; const began = new Promise<void>(resolve => { started = resolve; });
  f.pending(new Promise<Response>(resolve => { release = resolve; started(); })); const read = f.client.ownProfile(); await began; f.client.discard(); release(Response.json(me()));
  await expect(read).rejects.toMatchObject({ code: 'SESSION_INVALID' }); expect(f.client.getSnapshot().subject).toBeNull();
});
