import type { IdentityProvisionInput } from './identity-data';
import type { WorkforceReceipt, WorkforceWrite } from './workforce-data';
import type { FinanceCapabilityWrite } from './finance-capabilities-data';
import { networkOperation, parsePickupDay, parsePickupReceipt } from './network-data';
import type { NetworkWrite, PickupWrite } from './network-data';
import { maskIdentityEmail } from './identity-data';
/** Accepted SYSTEM session and bounded IAM/Administration operations. Bearer stays private. */
type Subject = Readonly<{ id: string; displayName: string; authorizationVersion: number }>;
type State = Readonly<{ status: 'loading' | 'guest' | 'authenticated'; subject: Subject | null; error: string | null }>;
type Ports = { fetch: typeof fetch; now: () => number; protocol: () => string; lock: <T>(work: () => Promise<T>) => Promise<T> };
export type OwnAdminProfile = Readonly<{ id: string; username: string; displayName: string; emailMasked: string; grants: readonly Readonly<{ role: string; scopeType: 'IDENTITY'; scopeId: string }>[] }>;
type Account = { id: string; displayName: string; signature: string; identityManagement: boolean; networkRead: boolean; networkWrite: boolean; realm: string; profile: OwnAdminProfile };
type ScopedCommand = { id?: string; version?: number; key: string; body: unknown; method: 'POST' | 'PUT'; expected: 200 | 201; tag: boolean; resultOperation: string };
type IdentityCommand = { operation: 'disable' | 'reactivate' | 'resend'; id: string; version: number; key: string; reason: string } | { operation: 'provision'; input: IdentityProvisionInput; key: string } | (ScopedCommand & { operation: 'workforce' | 'network' | 'pickup' });
export const workforceOperations = { invite: 'INVITE', resend: 'RESEND', cancel: 'CANCEL', disable: 'DISABLE', reactivate: 'REACTIVATE', grant: 'GRANT_SITE', revoke: 'REVOKE_SITE' } as const satisfies Record<WorkforceWrite['kind'], WorkforceReceipt['operation']>;
export class AdminSessionError extends Error {
  constructor(readonly code: string) { super(code); this.name = 'AdminSessionError'; }
}
const record = (value: unknown): value is Record<string, unknown> => !!value && typeof value === 'object' && !Array.isArray(value);
const uuid = (value: unknown): value is string => typeof value === 'string' && /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(value) && value !== '00000000-0000-0000-0000-000000000000';
const invalid = () => new AdminSessionError('RESPONSE_INVALID');
function account(value: unknown): Account {
  if (!record(value) || Object.keys(value).length !== 8 || !uuid(value.id) || typeof value.username !== 'string' || !/\S/u.test(value.username) || [...value.username].length > 80 || typeof value.email !== 'string' || value.email.length > 254 || typeof value.displayName !== 'string' || !value.displayName.trim() || [...value.displayName].length > 160 || value.status !== 'ACTIVE' || value.emailVerified !== true || !Number.isSafeInteger(value.version) || Number(value.version) < 1 || !Array.isArray(value.grants) || value.grants.length < 1 || value.grants.length > 7) throw invalid();
  const roles = new Set<string>(), realms = new Set<string>();
  for (const grant of value.grants as unknown[]) {
    if (!record(grant) || Object.keys(grant).length !== 3 || typeof grant.role !== 'string' || grant.scopeType !== 'IDENTITY' || !uuid(grant.scopeId) || roles.has(grant.role)) throw invalid();
    roles.add(grant.role); realms.add(grant.scopeId);
  }
  if (realms.size !== 1 || !(roles.size === 1 && roles.has('IDENTITY_MANAGEMENT')) && (!roles.has('ADMIN_DASHBOARD_READ') || [...roles].some(role => !['ADMIN_DASHBOARD_READ', 'ADMIN_MERCHANT_READ', 'ADMIN_NETWORK_READ', 'ADMIN_SHIPMENT_READ', 'ADMIN_FINANCE_READ', 'ADMIN_TECHNICAL_READ', 'ADMIN_NETWORK_WRITE'].includes(role)))) throw invalid();
  if (roles.has('ADMIN_NETWORK_WRITE') && !roles.has('ADMIN_NETWORK_READ')) throw invalid();
  const profile: OwnAdminProfile = Object.freeze({ id: value.id, username: value.username, displayName: value.displayName, emailMasked: maskIdentityEmail(value.email), grants: Object.freeze([...roles].sort().map(role => Object.freeze({ role, scopeType: 'IDENTITY' as const, scopeId: [...realms][0] }))) });
  return { id: value.id, displayName: value.displayName, signature: JSON.stringify([value.version, [...realms].sort(), [...roles].sort()]), networkRead: roles.has('ADMIN_DASHBOARD_READ') && roles.has('ADMIN_NETWORK_READ'), networkWrite: roles.has('ADMIN_DASHBOARD_READ') && roles.has('ADMIN_NETWORK_READ') && roles.has('ADMIN_NETWORK_WRITE'), identityManagement: roles.size === 1 && roles.has('IDENTITY_MANAGEMENT'), realm: [...realms][0], profile };
}
const browserLock: Ports['lock'] = work => typeof navigator !== 'undefined' && navigator.locks
  ? navigator.locks.request('argopost.system.session', work)
  : Promise.reject(new AdminSessionError('UNSUPPORTED_BROWSER'));

export function createAdminSession(ports: Ports = { fetch: (...args) => fetch(...args), now: Date.now, protocol: () => location.protocol, lock: browserLock }) {
  let token: string | undefined;
  let expiresAt = 0;
  let signature: string | undefined, authorizationVersion = 0;
  let identityManagement = false, networkRead = false, networkWrite = false;
  const pendingPickup = new Map<string, PickupWrite>();
  const pendingNetwork = new Map<string, NetworkWrite>();
  let identityRealm: string | undefined;
  let state: State = Object.freeze({ status: 'loading', subject: null, error: null });
  let initialization: Promise<void> | undefined;
  const listeners = new Set<() => void>();
  const publish = (next: State) => { state = Object.freeze(next); listeners.forEach(fn => fn()); };
  const forget = (error: string | null = null) => { token = undefined; expiresAt = 0; signature = undefined; identityManagement = false; networkRead = false; networkWrite = false; identityRealm = undefined; publish({ status: 'guest', subject: null, error }); };
  const admit = (current: Account) => { if (signature !== current.signature) authorizationVersion++; signature = current.signature; identityManagement = current.identityManagement; networkRead = current.networkRead; networkWrite = current.networkWrite; identityRealm = current.realm; publish({ status: 'authenticated', subject: Object.freeze({ id: current.id, displayName: current.displayName, authorizationVersion }), error: null }); };
  async function request(operation: 'csrf' | 'login' | 'refresh' | 'me' | 'logout', body?: unknown, csrf?: string) {
    if (ports.protocol() !== 'https:') throw new AdminSessionError('HTTPS_REQUIRED');
    const read = operation === 'csrf' || operation === 'me';
    const headers: Record<string, string> = {};
    if (csrf) headers['X-CSRF-Token'] = csrf;
    if (operation === 'me') { if (!token) throw new AdminSessionError('SESSION_INVALID'); headers.Authorization = 'Bearer ' + token; }
    if (body !== undefined) headers['Content-Type'] = 'application/json';
    let response: Response;
    try { response = await ports.fetch('/api/v1/auth/' + operation, { method: read ? 'GET' : 'POST', body: body === undefined ? undefined : JSON.stringify(body), headers, credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(15000) }); }
    catch { throw new AdminSessionError(read ? 'NETWORK_UNAVAILABLE' : 'OUTCOME_UNKNOWN'); }
    if (!response.ok) {
      // Never display or retain raw provider messages, exception bodies or identifiers.
      throw new AdminSessionError(response.status === 429 ? 'RATE_LIMITED' : response.status === 401 ? operation === 'login' ? 'INVALID_CREDENTIALS' : 'SESSION_INVALID' : response.status === 403 ? 'ACCESS_DENIED' : 'SERVICE_UNAVAILABLE');
    }
    if (response.status !== (operation === 'logout' ? 204 : 200)) throw invalid();
    const text = await response.text().catch(() => { throw new AdminSessionError(read ? 'NETWORK_UNAVAILABLE' : 'OUTCOME_UNKNOWN'); });
    if (operation === 'logout') { if (response.status !== 204 || text !== '') throw invalid(); return undefined; }
    if (text.length > 65536 || !response.headers.get('Content-Type')?.toLowerCase().startsWith('application/json')) throw invalid();
    try { return JSON.parse(text) as unknown; } catch { throw invalid(); }
  }
  async function csrf() {
    const value = await request('csrf');
    if (!record(value) || Object.keys(value).length !== 1 || typeof value.csrfToken !== 'string' || value.csrfToken.length < 16 || value.csrfToken.length > 4096) throw invalid();
    return value.csrfToken;
  }
  async function establish(value: unknown) {
    if (!record(value) || Object.keys(value).length !== 5 || typeof value.accessToken !== 'string' || !/^[A-Za-z0-9_.-]{32,8192}$/.test(value.accessToken) || value.tokenType !== 'Bearer' || !Number.isSafeInteger(value.expiresIn) || Number(value.expiresIn) < 1 || Number(value.expiresIn) > 900 || typeof value.sessionExpiresAt !== 'string' || !Number.isFinite(Date.parse(value.sessionExpiresAt)) || Date.parse(value.sessionExpiresAt) <= ports.now()) throw invalid();
    const initial = account(value.user);
    token = value.accessToken;
    expiresAt = Math.min(ports.now() + Number(value.expiresIn) * 1000, Date.parse(value.sessionExpiresAt));
    const current = account(await request('me'));
    if (current.id !== initial.id) throw invalid();
    admit(current);
  }
  async function restore() {
    try { await ports.lock(async () => { await establish(await request('refresh', undefined, await csrf())); }); }
    catch (error) { forget(error instanceof AdminSessionError ? error.code : 'SERVICE_UNAVAILABLE'); }
  }
  const workforceSitesType = 'application/vnd.argopost.workforce-sites.v2+json';
  /** Existing IAM HTTP contract, separate from Dashboard admission; never exposes the bearer. */
  async function identityRequest<T>(path: string, parse: (value: unknown) => T, command?: IdentityCommand, permission: 'iam' | 'network-read' | 'network-write' = 'iam') {
    try {
      if (ports.protocol() !== 'https:') throw new AdminSessionError('HTTPS_REQUIRED');
      if (state.status !== 'authenticated' || !token) throw new AdminSessionError('SESSION_INVALID');
      const requestedActor = state.subject?.id;
      if (expiresAt <= ports.now() + 30000) await establish(await request('refresh', undefined, await csrf()));
      if (state.status !== 'authenticated' || state.subject?.id !== requestedActor) throw new AdminSessionError('SESSION_INVALID');
      const siteCatalog = !command && path.startsWith('/api/v1/admin/workforce/') && path.endsWith('/sites');
      const authorized = () => permission === 'iam' ? identityManagement : permission === 'network-write' ? networkWrite : networkRead;
      if (!authorized()) throw new AdminSessionError('ACCESS_DENIED');
      if (permission === 'iam' && command && command.operation !== 'provision' && command.id === state.subject?.id) throw new AdminSessionError('SELF_MANAGEMENT_FORBIDDEN');
      if (command?.operation === 'provision' && command.input.grants[0].scopeId !== identityRealm) throw new AdminSessionError('ACCESS_DENIED');
      const actor = state.subject?.id, generation = authorizationVersion;
      const workforce = command && 'body' in command ? command : undefined;
      const serialized = command ? JSON.stringify('body' in command ? command.body : command.operation === 'provision' ? command.input : { reason: command.reason }) : undefined;
      if (workforce && (serialized === undefined || new TextEncoder().encode(serialized).length > (command?.operation === 'network' ? 32768 : 16384))) throw new AdminSessionError('VALIDATION_FAILED');
      let response: Response;
      try { response = await ports.fetch(path, { method: workforce?.method ?? (command ? 'POST' : 'GET'), ...(command ? { body: serialized } : {}), headers: { Authorization: 'Bearer ' + token, ...(siteCatalog ? { Accept: workforceSitesType } : {}), ...(command ? { 'Content-Type': 'application/json', ...(command.operation === 'provision' || workforce && workforce.version === undefined ? {} : { 'If-Match': '"v' + command.version + '"' }), 'Idempotency-Key': command.key } : {}) }, credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(15000) }); }
      catch { throw new AdminSessionError(command ? 'OUTCOME_UNKNOWN' : 'NETWORK_UNAVAILABLE'); }
      if (state.status !== 'authenticated' || state.subject?.id !== actor || generation !== authorizationVersion) throw new AdminSessionError(command ? 'OUTCOME_UNKNOWN' : 'SESSION_INVALID');
      if (!response.ok) {
        if (command && response.status >= 500) throw new AdminSessionError('OUTCOME_UNKNOWN');
        const codes: Record<number, readonly string[]> = { 400: ['VALIDATION_FAILED', 'PRECONDITION_MALFORMED'], 403: ['SELF_MANAGEMENT_FORBIDDEN', 'AUTHORITY_REQUIRED'], 404: ['ACCOUNT_NOT_ACCESSIBLE', 'RESOURCE_NOT_FOUND'], 409: ['LAST_ADMIN_PROTECTED', 'IDEMPOTENCY_CONFLICT', 'INVALID_ACCOUNT_STATE', 'USERNAME_CONFLICT', 'IDENTITY_CONFLICT', 'STATE_CONFLICT', 'RESOURCE_IN_USE'], 412: ['PRECONDITION_STALE'], 428: ['PRECONDITION_REQUIRED'] };
        let code = response.status === 401 ? 'SESSION_INVALID' : response.status === 403 ? 'ACCESS_DENIED' : response.status === 404 ? 'RESOURCE_NOT_FOUND' : response.status === 412 ? 'PRECONDITION_STALE' : response.status === 429 ? 'RATE_LIMITED' : 'SERVICE_UNAVAILABLE';
        try { const text = await response.text(); if (text.length < 8192) { const body: unknown = JSON.parse(text); if (record(body) && typeof body.code === 'string' && codes[response.status]?.includes(body.code)) code = body.code === 'AUTHORITY_REQUIRED' ? 'ACCESS_DENIED' : body.code === 'ACCOUNT_NOT_ACCESSIBLE' ? 'RESOURCE_NOT_FOUND' : body.code; } } catch { /* Never expose provider diagnostics. */ }
        throw new AdminSessionError(code);
      }
      try {
        const text = await response.text();
        const expected = workforce?.expected ?? (command?.operation === 'provision' ? 201 : command?.operation === 'resend' ? 202 : 200);
        const mediaType = response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase();
        if (response.status !== expected || text.length > 1048576 || !(mediaType === 'application/json' || siteCatalog && mediaType === workforceSitesType) || response.headers.get('Cache-Control') !== 'no-store') throw invalid();
        const value: unknown = JSON.parse(text);
        if (mediaType === workforceSitesType && (!record(value) || !Array.isArray(value.grantablePermissions))) throw invalid();
        if (!workforce && command?.operation !== 'resend' && (command || /^\/api\/v1\/admin\/users\/[a-f0-9-]{36}$/.test(path)) && (!record(value) || response.headers.get('ETag') !== '"v' + value.version + '"' || command && command.operation !== 'provision' && (!Number.isSafeInteger(value.version) || Number(value.version) <= Number(command.version)))) throw invalid();
        if (workforce && (!record(value) || value.operationId !== workforce.key || workforce.id !== undefined && value.targetId !== workforce.id || workforce.operation !== 'pickup' && value.operation !== workforce.resultOperation || workforce.tag && response.headers.get('ETag') !== '"v' + value.committedVersion + '"' || workforce.resultOperation === 'INVITE' && response.headers.get('Location') !== '/api/v1/admin/workforce/' + value.targetId)) throw invalid();
        if (command?.operation === 'network' && (!record(value) || response.headers.get('Location') !== '/api/v1/admin/' + (command.resultOperation.startsWith('COVERAGE_') ? 'network-coverage/' : command.resultOperation.startsWith('SITE_') ? 'carrier-sites/' : 'carrier-links/') + value.targetId)) throw invalid();
        if (!command && /^\/api\/v1\/admin\/(workforce|network-coverage)\/[a-f0-9-]{36}$/.test(path) && (!record(value) || response.headers.get('ETag') !== '"v' + value.version + '"')) throw invalid();
        if (!command && /^\/api\/v1\/admin\/workforce\/[a-f0-9-]{36}\/finance-capabilities$/.test(path) && (!record(value) || response.headers.get('ETag') !== '"v' + value.targetVersion + '"')) throw invalid();
        if (!command && /^\/api\/v1\/admin\/workforce\/[a-f0-9-]{36}\/finance-capability-commands\/[a-f0-9-]{36}$/.test(path) && (!record(value) || response.headers.get('ETag') !== '"v' + value.committedVersion + '"')) throw invalid();
        if (command?.operation === 'provision' && (!record(value) || !uuid(value.id) || value.id === actor || response.headers.get('Location') !== '/api/v1/admin/users/' + value.id || value.username !== command.input.username || value.displayName !== command.input.displayName || value.email !== command.input.email)) throw invalid();
        const result = parse(value);
        if (state.status !== 'authenticated' || state.subject?.id !== actor || generation !== authorizationVersion || !authorized()) throw new AdminSessionError('SESSION_INVALID');
        return result;
      } catch (failure) { if (failure instanceof AdminSessionError && failure.code === 'SESSION_INVALID') throw failure; throw new AdminSessionError(command ? 'OUTCOME_UNKNOWN' : 'RESPONSE_INVALID'); }
    } catch (failure) { if (failure instanceof AdminSessionError && failure.code === 'SESSION_INVALID') forget('SESSION_INVALID'); throw failure; }
  }
  return {
    getSnapshot: () => state,
    subscribe: (fn: () => void) => { listeners.add(fn); return () => { listeners.delete(fn); }; },
    initialize: () => initialization ??= restore(),
    discard: () => forget('SESSION_INVALID'),
    hasIdentityManagement: () => state.status === 'authenticated' && identityManagement,
    hasNetworkRead: () => state.status === 'authenticated' && networkRead,
    pickupDay: (id: string, date: string) => ports.lock(async () => {
      if (!uuid(id) || !/^\d{4}-\d{2}-\d{2}$/.test(date)) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/carrier-sites/' + id + '/pickup-calendar?date=' + date,
        value => parsePickupDay(value, id, date), undefined, 'network-read');
    }),
    pendingPickup: (id: string) => structuredClone(pendingPickup.get(state.subject?.id + '/' + id)),
    writePickup: (input: PickupWrite) => ports.lock(async () => {
      if (!networkWrite || !state.subject) throw new AdminSessionError('ACCESS_DENIED');
      const { stationId, key, body } = structuredClone(input);
      if (!uuid(stationId) || !uuid(key)) throw new AdminSessionError('VALIDATION_FAILED');
      const scope = state.subject.id + '/' + stationId;
      const prior = pendingPickup.get(scope);
      if (prior && JSON.stringify(prior) !== JSON.stringify({ stationId, key, body })) throw new AdminSessionError('OUTCOME_UNKNOWN');
      pendingPickup.set(scope, { stationId, key, body });
      try {
        const result = await identityRequest('/api/v1/admin/carrier-sites/' + stationId + '/pickup-calendar',
          value => parsePickupReceipt(value, { stationId, key, body }),
          { operation: 'pickup', key, body, method: 'POST', expected: 200, tag: true, resultOperation: body.operation }, 'network-write');
        pendingPickup.delete(scope);
        return result;
      } catch (error) {
        if (error instanceof AdminSessionError && !['OUTCOME_UNKNOWN', 'SESSION_INVALID'].includes(error.code)) pendingPickup.delete(scope);
        throw error;
      }
    }),
    hasNetworkWrite: () => state.status === 'authenticated' && networkWrite,
    pendingNetwork: () => { const id = state.subject?.id;return id && pendingNetwork.has(id) ? structuredClone(pendingNetwork.get(id)!) : undefined; },
    networkRead: <T>(kind: 'site' | 'link' | 'receipt', id: string, parse: (value: unknown) => T, before?: number): Promise<T> => ports.lock(async () => {
      if (!['site', 'link', 'receipt'].includes(kind) || !uuid(id) || before !== undefined && (!Number.isSafeInteger(before) || before < 1 || kind === 'receipt')) throw new AdminSessionError('VALIDATION_FAILED');
      const path = kind === 'receipt' ? '/api/v1/admin/carrier-commands/' + id : '/api/v1/admin/carrier-' + (kind === 'site' ? 'sites/' : 'links/') + id + '/versions?' + new URLSearchParams({ limit: '20', ...(before === undefined ? {} : { before: String(before) }) });
      return identityRequest(path, parse, undefined, kind === 'receipt' ? 'network-write' : 'network-read');
    }),
    coverageRead: <T>(operation: 'list' | 'detail', parse: (value: unknown) => T, options: { target?: string; after?: string } = {}): Promise<T> => ports.lock(async () => {
      if (!['list', 'detail'].includes(operation) || operation === 'detail' && (!uuid(options.target) || options.after !== undefined) || operation === 'list' && (options.target !== undefined || options.after !== undefined && !uuid(options.after))) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/network-coverage' + (operation === 'detail' ? '/' + options.target : '?' + new URLSearchParams({ limit: '20', ...(options.after ? { after: options.after } : {}) })), parse, undefined, 'network-read');
    }),
    networkWrite: <T>(input: NetworkWrite, parse: (value: unknown) => T): Promise<T> => ports.lock(async () => {
      if (!input || !['site', 'link', 'coverage'].includes(input.kind) || !uuid(input.key) || input.target !== undefined && (!uuid(input.target) || !Number.isSafeInteger(input.version) || Number(input.version) < 1) || input.target === undefined && input.version !== undefined) throw new AdminSessionError('VALIDATION_FAILED');
      const actor = state.subject?.id;if (!actor || !networkWrite) throw new AdminSessionError('ACCESS_DENIED');
      const command = structuredClone(input), existing = pendingNetwork.get(actor);
      if (existing && JSON.stringify(existing) !== JSON.stringify(command)) throw new AdminSessionError('OUTCOME_UNKNOWN');
      pendingNetwork.set(actor, command);
      const root = command.kind === 'coverage' ? '/api/v1/admin/network-coverage' : '/api/v1/admin/carrier-' + (command.kind === 'site' ? 'sites' : 'links');
      try {
        const result = await identityRequest(root + (command.target ? '/' + command.target + (command.kind === 'coverage' ? '/publish' : '/versions') : ''), parse, { operation: 'network', id: command.target, version: command.version, key: command.key, body: command.body, method: 'POST', expected: command.kind === 'coverage' && command.target ? 200 : 201, tag: true, resultOperation: networkOperation(command) }, 'network-write');
        pendingNetwork.delete(actor);return result;
      } catch (error) { if (error instanceof AdminSessionError && !['OUTCOME_UNKNOWN', 'SESSION_INVALID'].includes(error.code)) pendingNetwork.delete(actor);throw error; }
    }),
    resolveNetwork: (key: string) => { const actor = state.subject?.id;if (actor && pendingNetwork.get(actor)?.key === key) pendingNetwork.delete(actor); },

    iamOperationsRead: <T>(target: string, operation: 'delivery' | 'events', parameters: URLSearchParams, parse: (value: unknown) => T): Promise<T> => ports.lock(async () => {
      if (!uuid(target) || !['delivery', 'events'].includes(operation) || [...parameters.keys()].some(key => operation === 'delivery' || !['from', 'to', 'type', 'before', 'limit'].includes(key)) || [...parameters.keys()].some(key => parameters.getAll(key).length !== 1)) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/users/' + target + (operation === 'delivery' ? '/invitation-delivery' : '/my-administration-events') + (parameters.size ? '?' + parameters.toString() : ''), parse);
    }),
    /** Existing self endpoint only; no Dashboard/IAM directory permission is inferred. */
    ownProfile: (): Promise<OwnAdminProfile> => ports.lock(async () => {
      try {
        if (state.status !== 'authenticated' || !token) throw new AdminSessionError('SESSION_INVALID');
        if (expiresAt <= ports.now() + 30000) await establish(await request('refresh', undefined, await csrf()));
        const actor = state.subject?.id, generation = authorizationVersion;
        const current = account(await request('me'));
        if (state.status !== 'authenticated' || state.subject?.id !== actor || current.id !== actor || generation !== authorizationVersion || current.signature !== signature) throw new AdminSessionError('SESSION_INVALID');
        return current.profile;
      } catch (failure) { if (failure instanceof AdminSessionError && failure.code === 'SESSION_INVALID') forget('SESSION_INVALID'); throw failure; }
    }),
    securityEventsRead: <T>(parameters: URLSearchParams, parse: (value: unknown) => T): Promise<T> => ports.lock(async () => {
      if ([...parameters.keys()].some(key => !['from', 'to', 'type', 'before', 'limit'].includes(key)) || [...parameters.keys()].some(key => parameters.getAll(key).length !== 1)) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/security-events?' + parameters.toString(), parse);
    }),
    staffDirectoryRead: <T>(parse: (value: unknown) => T, target?: string, after?: string): Promise<T> => ports.lock(async () => {
      if (target !== undefined && !uuid(target) || after !== undefined && !uuid(after) || target !== undefined && after !== undefined) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/staff' + (target ? '/' + target : '?' + new URLSearchParams({ limit: '25', ...(after ? { after } : {}) })), parse);
    }),
    workforceRead: <T>(operation: 'list' | 'detail' | 'sites' | 'receipt', parse: (value: unknown) => T, options: { target?: string; key?: string; purpose?: string; state?: string; after?: string } = {}): Promise<T> => ports.lock(async () => {
      if (!['list', 'detail', 'sites', 'receipt'].includes(operation) || ['detail', 'sites'].includes(operation) && !uuid(options.target) || operation === 'receipt' && !uuid(options.key) || options.after !== undefined && !uuid(options.after) || options.purpose !== undefined && !['SUPPORT', 'OPERATIONS', 'COURIER', 'FINANCE'].includes(options.purpose) || options.state !== undefined && !['PENDING_ACTIVATION', 'ACTIVE', 'DISABLED'].includes(options.state)) throw new AdminSessionError('VALIDATION_FAILED');
      const parameters = new URLSearchParams({ limit: '20', ...(options.purpose ? { purpose: options.purpose } : {}), ...(options.state ? { state: options.state } : {}), ...(options.after ? { after: options.after } : {}) });
      const path = operation === 'receipt' ? '/api/v1/admin/workforce-commands/' + options.key : '/api/v1/admin/workforce' + (operation === 'list' ? '?' + parameters : '/' + options.target + (operation === 'sites' ? '/sites' : ''));
      return identityRequest(path, parse);
    }),
    workforceWrite: <T>(input: WorkforceWrite, parse: (value: unknown) => T): Promise<T> => ports.lock(async () => {
      if (!input || !uuid(input.key) || !['invite', 'resend', 'cancel', 'disable', 'reactivate', 'grant', 'revoke'].includes(input.kind) || input.kind !== 'invite' && (!uuid(input.target) || !Number.isSafeInteger(input.version) || input.version < 1) || input.kind === 'revoke' && !uuid(input.grantId)) throw new AdminSessionError('VALIDATION_FAILED');
      const command = structuredClone(input), target = command.kind === 'invite' ? undefined : command.target;
      const suffix = command.kind === 'invite' ? '/invitations' : '/' + target + (command.kind === 'grant' ? '/sites' : command.kind === 'revoke' ? '/sites/' + command.grantId + '/revoke' : ['resend', 'cancel'].includes(command.kind) ? '/invitation/' + command.kind : '/state');
      const body = command.kind === 'invite' || command.kind === 'grant' ? command.body : command.kind === 'disable' || command.kind === 'reactivate' ? { state: command.kind === 'disable' ? 'DISABLED' : 'ACTIVE', reason: command.reason } : { reason: command.reason };
      return identityRequest('/api/v1/admin/workforce' + suffix, parse, { operation: 'workforce', id: target, version: command.kind === 'invite' ? undefined : command.version, key: command.key, body, method: command.kind === 'disable' || command.kind === 'reactivate' ? 'PUT' : 'POST', expected: command.kind === 'invite' || command.kind === 'grant' ? 201 : 200, tag: !['grant', 'revoke'].includes(command.kind), resultOperation: workforceOperations[command.kind] });
    }),
    financeCapabilitiesRead: <T>(target: string, parse: (value: unknown) => T, key?: string): Promise<T> => ports.lock(async () => {
      if (!uuid(target) || key !== undefined && !uuid(key)) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/workforce/' + target + (key ? '/finance-capability-commands/' + key : '/finance-capabilities'), parse);
    }),
    financeCapabilitiesWrite: <T>(input: FinanceCapabilityWrite, parse: (value: unknown) => T): Promise<T> => ports.lock(async () => {
      if (!input || !['grant', 'revoke'].includes(input.kind) || !uuid(input.key) || !uuid(input.target) || !Number.isSafeInteger(input.version) || input.version < 1 || input.kind === 'revoke' && (!uuid(input.capabilityId) || !Number.isSafeInteger(input.capabilityVersion) || input.capabilityVersion < 1)) throw new AdminSessionError('VALIDATION_FAILED');
      const command = structuredClone(input);
      return identityRequest('/api/v1/admin/workforce/' + command.target + '/finance-capabilities' + (command.kind === 'revoke' ? '/' + command.capabilityId + '/revoke' : ''), parse, { operation: 'workforce', id: command.target, version: command.version, key: command.key, body: command.kind === 'grant' ? command.body : { expectedVersion: command.capabilityVersion, reason: command.reason }, method: 'POST', expected: command.kind === 'grant' ? 201 : 200, tag: true, resultOperation: command.kind === 'grant' ? 'GRANT' : 'REVOKE' });
    }),
    identityProvision: <T>(input: IdentityProvisionInput, key: string, parse: (value: unknown) => T): Promise<T> => ports.lock(async () => {
      if (!input || Object.keys(input).length !== 4 || !uuid(key) || !Array.isArray(input.grants) || input.grants.length !== 1 || !record(input.grants[0]) || Object.keys(input.grants[0]).length !== 3 || input.grants[0].role !== 'IDENTITY_MANAGEMENT' || input.grants[0].scopeType !== 'IDENTITY' || !uuid(input.grants[0].scopeId) || ![input.username, input.displayName, input.email].every(value => typeof value === 'string' && !!value.trim() && !/[\uD800-\uDFFF]/u.test(value)) || [...input.username].length > 80 || [...input.displayName].length > 160 || input.email.length > 254 || !/^[^\s@]+@[^\s@]+$/.test(input.email)) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/users', parse, { operation: 'provision', input: structuredClone(input), key });
    }),
    identityResend: (id: string, version: number, key: string, reason: string): Promise<void> => ports.lock(async () => {
      if (!uuid(id) || !uuid(key) || !Number.isSafeInteger(version) || version < 1 || !reason.trim() || [...reason].length > 300 || /[\uD800-\uDFFF]/u.test(reason)) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/users/' + id + '/invitation', value => { if (!record(value) || Object.keys(value).length !== 1 || value.message !== 'If eligible, instructions will be sent.') throw invalid(); }, { operation: 'resend', id, version, key, reason });
    }),
    identityRead: <T>(operation: 'users' | 'user' | 'roles' | 'scopes', parse: (value: unknown) => T, target?: string, cursor?: string): Promise<T> => ports.lock(async () => {
      if (!['users', 'user', 'roles', 'scopes'].includes(operation) || (operation === 'user' ? !uuid(target) : target !== undefined) || cursor !== undefined && (operation !== 'users' || !/^[A-Za-z0-9_-]{1,512}$/.test(cursor))) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/' + (operation === 'user' ? 'users/' + target : operation) + (operation === 'users' ? '?' + new URLSearchParams({ limit: '25', ...(cursor ? { cursor } : {}) }) : ''), parse);
    }),
    identityWrite: <T>(operation: 'disable' | 'reactivate', id: string, version: number, key: string, reason: string, parse: (value: unknown) => T): Promise<T> => ports.lock(async () => {
      if (!['disable', 'reactivate'].includes(operation) || !uuid(id) || !uuid(key) || !Number.isSafeInteger(version) || version < 1 || !reason.trim() || [...reason].length > 300 || /[\uD800-\uDFFF]/u.test(reason)) throw new AdminSessionError('VALIDATION_FAILED');
      return identityRequest('/api/v1/admin/users/' + id + '/' + operation, parse, { operation, id, version, key, reason });
    }),
    read: <T>(operation: 'context' | 'dashboard' | 'shipments' | 'merchant-applications' | 'network' | 'platform' | 'notifications' | 'configuration' | 'shipment-detail' | 'governance-context' | 'application-list' | 'application-detail' | 'application-revisions' | 'application-review-data' | 'reviewer-candidates' | 'application-events' | 'organization-list' | 'organization-detail' | 'audit' | 'work-items' | 'carrier-sites' | 'carrier-site', parameters: URLSearchParams, parse: (value: unknown) => T, resourceId?: string, version?: 2): Promise<T> => ports.lock(async () => {
      try {
        if (!['context', 'dashboard', 'shipments', 'merchant-applications', 'network', 'platform', 'notifications', 'configuration', 'shipment-detail', 'governance-context', 'application-list', 'application-detail', 'application-revisions', 'application-review-data', 'reviewer-candidates', 'application-events', 'organization-list', 'organization-detail', 'audit', 'work-items', 'carrier-sites', 'carrier-site'].includes(operation) || (['shipment-detail', 'application-detail', 'application-revisions', 'application-review-data', 'application-events', 'organization-detail', 'carrier-site'].includes(operation) ? !uuid(resourceId) : resourceId !== undefined)) throw new AdminSessionError('VALIDATION_FAILED');
        if (ports.protocol() !== 'https:') throw new AdminSessionError('HTTPS_REQUIRED');
        if (state.status !== 'authenticated' || !token) throw new AdminSessionError('SESSION_INVALID');
        if (expiresAt <= ports.now() + 30000) await establish(await request('refresh', undefined, await csrf()));
        if (operation === 'configuration' && (parameters.size > 0 || version !== undefined)) throw new AdminSessionError('VALIDATION_FAILED');
        const readingActor = state.subject?.id, readingGeneration = authorizationVersion;
        const path = operation === 'carrier-sites' ? '/api/v1/admin/carrier-sites' : operation === 'carrier-site' ? '/api/v1/admin/carrier-sites/' + resourceId : operation === 'notifications' ? '/api/v1/admin/notifications' : operation === 'configuration' ? '/api/v1/admin/platform/configuration' : operation === 'work-items' ? '/api/v1/admin/work-items' : operation === 'audit' ? '/api/v1/admin/audit' : operation === 'organization-list' ? '/api/v1/admin/merchant-organizations' : operation === 'organization-detail' ? '/api/v1/admin/merchant-organizations/' + resourceId : operation === 'shipment-detail' ? '/api/v1/admin/shipments/' + resourceId : operation === 'reviewer-candidates' ? '/api/v1/admin/merchant-governance/reviewer-candidates' : operation === 'governance-context' ? '/api/v1/admin/merchant-governance/context' : operation === 'application-list' ? '/api/v1/admin/merchant-applications' : ['application-detail', 'application-revisions', 'application-review-data', 'application-events'].includes(operation) ? '/api/v1/admin/merchant-applications/' + resourceId + (operation === 'application-revisions' ? '/revisions' : operation === 'application-review-data' ? '/review-data' : operation === 'application-events' ? '/events' : '') : '/api/v1/admin/dashboard' + (operation === 'dashboard' ? '' : '/' + operation);
        let response: Response;
        try { response = await ports.fetch(path + (parameters.size ? '?' + parameters.toString() : ''), { method: 'GET', headers: { Authorization: 'Bearer ' + token, ...(version === 2 ? { Accept: 'application/vnd.argopost.admin-dashboard.v2+json' } : {}) }, credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(15000) }); }
        catch { throw new AdminSessionError('NETWORK_UNAVAILABLE'); }
        if (!response.ok) throw new AdminSessionError(response.status === 401 ? 'SESSION_INVALID' : response.status === 403 ? 'ACCESS_DENIED' : response.status === 404 ? 'RESOURCE_NOT_FOUND' : response.status === 409 ? 'SNAPSHOT_EXPIRED' : response.status === 422 ? 'SOURCE_UNAVAILABLE' : response.status === 406 ? 'NOT_ACCEPTABLE' : response.status === 400 ? 'VALIDATION_FAILED' : 'SERVICE_UNAVAILABLE');
        const text = await response.text();
        if (operation === 'configuration' || operation === 'notifications') {
          if (state.status !== 'authenticated' || state.subject?.id !== readingActor || authorizationVersion !== readingGeneration) throw new AdminSessionError('SESSION_INVALID');
          if (text.length > 16384 || response.headers.get('Cache-Control') !== 'no-store' || response.headers.get('Referrer-Policy') !== 'no-referrer' || response.headers.get('X-Content-Type-Options') !== 'nosniff' || !uuid(response.headers.get('X-Request-Id'))) throw invalid();
        }
        if (response.status !== 200 || text.length > 1048576 || !response.headers.get('Content-Type')?.toLowerCase().startsWith(version === 2 ? 'application/vnd.argopost.admin-dashboard.v2+json' : 'application/json')) throw invalid();
        let value: unknown; try { value = JSON.parse(text); } catch { throw invalid(); }
        try { return parse(value); } catch (failure) { if (failure instanceof AdminSessionError) throw failure; throw invalid(); }
      } catch (failure) { if (failure instanceof AdminSessionError && failure.code === 'SESSION_INVALID') forget('SESSION_INVALID'); throw failure; }
    }),
    governanceView: <T>(operation: 'application-search' | 'organization-search' | 'comparison' | 'profile' | 'members' | 'comments' | 'checks', body: unknown, parse: (value: unknown) => T, resourceId?: string): Promise<T> => ports.lock(async () => {
      try {
        const routes = { 'application-search': '/api/v1/admin/merchant-applications/search', 'organization-search': '/api/v1/admin/merchant-organizations/search', comparison: '/api/v1/admin/merchant-applications/' + resourceId + '/revision-comparisons', profile: '/api/v1/admin/merchant-organizations/' + resourceId + '/profile-disclosures', members: '/api/v1/admin/merchant-organizations/' + resourceId + '/membership-disclosures', comments: '/api/v1/admin/merchant-applications/' + resourceId + '/comment-disclosures', checks: '/api/v1/admin/merchant-applications/' + resourceId + '/checks' };
        if (!Object.hasOwn(routes, operation) || (operation.endsWith('-search') ? resourceId !== undefined : !uuid(resourceId))) throw new AdminSessionError('VALIDATION_FAILED');
        if (ports.protocol() !== 'https:') throw new AdminSessionError('HTTPS_REQUIRED');
        if (state.status !== 'authenticated' || !state.subject || !token) throw new AdminSessionError('SESSION_INVALID');
        if (expiresAt <= ports.now() + 30000) await establish(await request('refresh', undefined, await csrf()));
        const actor = state.subject?.id, generation = authorizationVersion, serialized = JSON.stringify(body);
        if (serialized === undefined || new TextEncoder().encode(serialized).length > 32768) throw new AdminSessionError('VALIDATION_FAILED');
        let response: Response;
        try { response = await ports.fetch(routes[operation], { method: operation === 'checks' ? 'GET' : 'POST', ...(operation === 'checks' ? {} : { body: serialized }), headers: { Authorization: 'Bearer ' + token, ...(operation === 'checks' ? {} : { 'Content-Type': 'application/json' }) }, credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(15000) }); } catch { throw new AdminSessionError('NETWORK_UNAVAILABLE'); }
        if (state.status !== 'authenticated' || state.subject?.id !== actor || authorizationVersion !== generation) throw new AdminSessionError('SESSION_INVALID');
        if (!response.ok) throw new AdminSessionError(response.status === 401 ? 'SESSION_INVALID' : response.status === 403 ? 'ACCESS_DENIED' : response.status === 404 ? 'RESOURCE_NOT_FOUND' : response.status === 409 ? 'SNAPSHOT_EXPIRED' : response.status === 422 ? 'SOURCE_UNAVAILABLE' : response.status === 400 ? 'VALIDATION_FAILED' : 'SERVICE_UNAVAILABLE');
        const text = await response.text();if (response.status !== 200 || text.length > 1048576 || !response.headers.get('Content-Type')?.toLowerCase().startsWith('application/json')) throw invalid();
        try { return parse(JSON.parse(text)); } catch { throw invalid(); }
      } catch (failure) { if (failure instanceof AdminSessionError && failure.code === 'SESSION_INVALID') forget('SESSION_INVALID');throw failure; }
    }),
    governanceWrite: <T>(operation: 'comment' | 'assignment' | 'review' | 'information' | 'stepup' | 'rejection' | 'approval' | 'suspension' | 'reinstatement', applicationId: string, version: number, key: string, body: unknown, parse: (value: unknown) => T): Promise<T> => ports.lock(async () => {
      try {
        const routes = { comment: 'review-comments', assignment: 'review-assignment', review: 'review', information: 'request-information', stepup: 'governance-reauthentications', rejection: 'rejection', approval: 'approval', suspension: 'suspension', reinstatement: 'reinstatement' } as const;
        if (!Object.hasOwn(routes, operation) || !uuid(applicationId) || !uuid(key) || !Number.isSafeInteger(version) || version < 1) throw new AdminSessionError('VALIDATION_FAILED');
        if (ports.protocol() !== 'https:') throw new AdminSessionError('HTTPS_REQUIRED');
        if (state.status !== 'authenticated' || !state.subject || !token) throw new AdminSessionError('SESSION_INVALID');
        if (expiresAt <= ports.now() + 30000) await establish(await request('refresh', undefined, await csrf()));
        const actor = state.subject?.id, generation = authorizationVersion, serialized = JSON.stringify(body);
        if (serialized === undefined || new TextEncoder().encode(serialized).length > 32768) throw new AdminSessionError('VALIDATION_FAILED');
        let response: Response;
        try { response = await ports.fetch(operation === 'stepup' ? '/api/v1/admin/governance-reauthentications' : (['suspension', 'reinstatement'].includes(operation) ? '/api/v1/admin/merchant-organizations/' : '/api/v1/admin/merchant-applications/') + applicationId + '/' + routes[operation], { method: 'POST', body: serialized, headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json', ...(operation === 'stepup' ? {} : { 'If-Match': '"v' + version + '"' }), 'Idempotency-Key': key }, credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(15000) }); }
        catch { throw new AdminSessionError('OUTCOME_UNKNOWN'); }
        if (state.status !== 'authenticated' || state.subject?.id !== actor || authorizationVersion !== generation) throw new AdminSessionError('SESSION_INVALID');
        if (!response.ok) {
          const fallback = response.status === 401 ? 'SESSION_INVALID' : response.status === 403 ? 'ACCESS_DENIED' : response.status === 404 ? 'RESOURCE_NOT_FOUND' : response.status === 412 ? 'PRECONDITION_STALE' : response.status === 409 ? 'STATE_CONFLICT' : response.status === 422 ? 'SOURCE_UNAVAILABLE' : response.status === 406 ? 'NOT_ACCEPTABLE' : response.status === 400 ? 'VALIDATION_FAILED' : 'SERVICE_UNAVAILABLE';
          throw new AdminSessionError(fallback);
        }
        let text: string;try { text = await response.text(); } catch { throw new AdminSessionError('OUTCOME_UNKNOWN'); }
        if (response.status !== 200 || text.length > 1048576 || !response.headers.get('Content-Type')?.toLowerCase().startsWith('application/json')) throw invalid();
        try { return parse(JSON.parse(text) as unknown); } catch { throw invalid(); }
      } catch (failure) { if (failure instanceof AdminSessionError && failure.code === 'SESSION_INVALID') forget('SESSION_INVALID'); throw failure; }
    }),
    organizationCase: <T>(organizationId: string, operation: 'list' | 'detail' | 'events' | 'policies' | 'disclosures' | 'create' | 'assignment' | 'review' | 'request-information' | 'resubmission' | 'submission' | 'cancellation', parse: (value: unknown) => T, options: { caseId?: string; version?: number; key?: string; body?: unknown; cursor?: string; state?: string } = {}): Promise<T> => ports.lock(async () => {
      try {
        const writes = ['disclosures', 'create', 'assignment', 'review', 'request-information', 'resubmission', 'submission', 'cancellation'], write = writes.includes(operation);
        if (!uuid(organizationId) || !['list', 'detail', 'events', 'policies', ...writes].includes(operation) || !['list', 'create', 'policies'].includes(operation) && !uuid(options.caseId) || write && operation !== 'disclosures' && !uuid(options.key) || write && operation !== 'create' && (!Number.isSafeInteger(options.version) || Number(options.version) < 1)) throw new AdminSessionError('VALIDATION_FAILED');
        if (ports.protocol() !== 'https:') throw new AdminSessionError('HTTPS_REQUIRED');
        if (state.status !== 'authenticated' || !state.subject || !token) throw new AdminSessionError('SESSION_INVALID');
        if (expiresAt <= ports.now() + 30000) await establish(await request('refresh', undefined, await csrf()));
        const actor = state.subject?.id, generation = authorizationVersion, parameters = new URLSearchParams();
        if (!write && !['detail', 'policies'].includes(operation)) { parameters.set('size', '20');if (options.cursor) parameters.set('cursor', options.cursor);if (operation === 'list' && options.state) parameters.set('state', options.state); }
        const root = '/api/v1/admin/merchant-organizations/' + organizationId + '/governance-cases', suffix = ['list', 'create'].includes(operation) ? '' : '/' + options.caseId + (operation === 'detail' ? '' : '/' + operation);
        const serialized = write ? JSON.stringify(options.body) : undefined;if (write && (serialized === undefined || new TextEncoder().encode(serialized).length > 32768)) throw new AdminSessionError('VALIDATION_FAILED');
        let response: Response;
        try { response = await ports.fetch((operation === 'policies' ? '/api/v1/admin/merchant-organizations/' + organizationId + '/governance-policies' : root + suffix) + (parameters.size ? '?' + parameters.toString() : ''), { method: write ? 'POST' : 'GET', ...(write ? { body: serialized } : {}), headers: { Authorization: 'Bearer ' + token, ...(write ? { 'Content-Type': 'application/json', ...(operation === 'disclosures' ? {} : { 'Idempotency-Key': options.key! }), ...(['create', 'disclosures'].includes(operation) ? {} : { 'If-Match': '"v' + options.version + '"' }) } : {}) }, credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(15000) }); } catch { throw new AdminSessionError(write ? 'OUTCOME_UNKNOWN' : 'NETWORK_UNAVAILABLE'); }
        if (state.status !== 'authenticated' || state.subject?.id !== actor || authorizationVersion !== generation) throw new AdminSessionError('SESSION_INVALID');
        if (!response.ok) throw new AdminSessionError(response.status === 401 ? 'SESSION_INVALID' : response.status === 403 ? 'ACCESS_DENIED' : response.status === 404 ? 'RESOURCE_NOT_FOUND' : response.status === 412 ? 'PRECONDITION_STALE' : response.status === 409 ? 'STATE_CONFLICT' : response.status === 422 ? 'POLICY_UNAVAILABLE' : response.status === 400 ? 'VALIDATION_FAILED' : 'SERVICE_UNAVAILABLE');
        let value: string;try { value = await response.text(); } catch { throw new AdminSessionError(write ? 'OUTCOME_UNKNOWN' : 'NETWORK_UNAVAILABLE'); }
        if (value.length > 1048576 || !response.headers.get('Content-Type')?.toLowerCase().startsWith('application/json')) throw new AdminSessionError(write ? 'OUTCOME_UNKNOWN' : 'RESPONSE_INVALID');
        try { return parse(JSON.parse(value)); } catch { throw new AdminSessionError(write ? 'OUTCOME_UNKNOWN' : 'RESPONSE_INVALID'); }
      } catch (failure) { if (failure instanceof AdminSessionError && failure.code === 'SESSION_INVALID') forget('SESSION_INVALID');throw failure; }
    }),
    governanceEvidence: (applicationId: string, evidenceId: string): Promise<Blob> => ports.lock(async () => {
      try {
        if (!uuid(applicationId) || !uuid(evidenceId)) throw new AdminSessionError('VALIDATION_FAILED');
        if (ports.protocol() !== 'https:') throw new AdminSessionError('HTTPS_REQUIRED');
        if (state.status !== 'authenticated' || !state.subject || !token) throw new AdminSessionError('SESSION_INVALID');
        if (expiresAt <= ports.now() + 30000) await establish(await request('refresh', undefined, await csrf()));
        const actor = state.subject?.id, generation = authorizationVersion;let response: Response;
        try { response = await ports.fetch('/api/v1/admin/merchant-applications/' + applicationId + '/evidence/' + evidenceId + '/content?purpose=MERCHANT_REVIEW', { method: 'GET', headers: { Authorization: 'Bearer ' + token }, credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(15000) }); } catch { throw new AdminSessionError('NETWORK_UNAVAILABLE'); }
        if (!response.ok) throw new AdminSessionError(response.status === 401 ? 'SESSION_INVALID' : response.status === 403 ? 'ACCESS_DENIED' : response.status === 404 ? 'RESOURCE_NOT_FOUND' : 'SERVICE_UNAVAILABLE');
        const mime = response.headers.get('Content-Type')?.split(';')[0];
        if (response.status !== 200 || !mime || !['application/pdf', 'image/png', 'image/jpeg'].includes(mime) || response.headers.get('Cache-Control') !== 'no-store' || response.headers.get('X-Content-Type-Options') !== 'nosniff' || !response.headers.get('Content-Disposition')?.startsWith('attachment;') || !response.body) throw invalid();
        const reader = response.body.getReader(), chunks: Uint8Array<ArrayBuffer>[] = [];let size = 0;
        try { while (true) { const part = await reader.read();if (part.done) break;size += part.value.byteLength;if (size > 5242880) { await reader.cancel();throw invalid(); }chunks.push(Uint8Array.from(part.value)); } } finally { reader.releaseLock(); }
        if (size < 1 || state.status !== 'authenticated' || state.subject?.id !== actor || authorizationVersion !== generation) throw new AdminSessionError('SESSION_INVALID');
        return new Blob(chunks, { type: mime });
      } catch (failure) { if (failure instanceof AdminSessionError && failure.code === 'SESSION_INVALID') forget('SESSION_INVALID');throw failure; }
    }),
    checkSession: async () => {
      try { await ports.lock(async () => {
        if (state.status !== 'authenticated' || !state.subject) return;
        if (expiresAt <= ports.now() + 30000) await establish(await request('refresh', undefined, await csrf()));
        else {
          const current = account(await request('me'));
          if (current.id !== state.subject.id) throw invalid();
          admit(current);
        }
      }); }
      catch (error) { forget(error instanceof AdminSessionError ? error.code : 'SERVICE_UNAVAILABLE'); }
    },
    login: async (username: string, password: string) => {
      try { await ports.lock(async () => {
        forget();
        if (!/\S/u.test(username) || [...username].length > 80 || /[\uD800-\uDFFF]/u.test(username) || !password || /[\uD800-\uDFFF]/u.test(password) || new TextEncoder().encode(password).length > 72) throw new AdminSessionError('VALIDATION_FAILED');
        await establish(await request('login', { username, password }, await csrf()));
      }); }
      catch (error) { forget(error instanceof AdminSessionError ? error.code : 'SERVICE_UNAVAILABLE'); throw error; }
    },
    logout: async () => {
      try { await ports.lock(async () => { await request('logout', undefined, await csrf()); }); forget(); }
      catch (error) { forget('LOGOUT_UNCONFIRMED'); throw error; }
    },
  };
}
export const adminSession = createAdminSession();
