import { parseReturnPlan, parseReturnPlanReceipt, validReturnPlanSelection, validReturnPlanCommand, type ReturnPlanSelection, type ReturnPlanCommand } from './return-planning';
import { parseReturnApproval, parseReturnHandover, validReturnCommand, validReturnLookup, type ReturnApprovalSelection, type ReturnApprovalCommand, type ReturnLookup, type ReturnHandoverReceipt, type StationReturnCommand } from './return-handover';
import { settlementReceipt, settlementHistory, settlementPreview, type SettlementCommand, type Settlement, type SettlementPreview } from './settlement-history';
import { correctionOffer, correctionReceipt, type Correction } from './cashier-corrections';
import { reviewInstruction, reviewReceipt, type ReviewInstruction } from './finance-review-data';
import { businessDate, previewSummary, closeReceipt, type ReconciliationPreview, historyBody, historyPage, type HistoryCursor, type HistoryQuery, type HistoryView, type Period } from './reconciliation-data';
import { clearOperationsInvitation, withOperationsInvitation } from './operations-invitation-proof';
import { scanBody, scanReceipt, confirmationBody, stationReceipt, type HandbackScan, type HandbackConfirmation } from './station-handback';
import { claimEvidenceList, evidenceTransfer } from './claim-evidence';
import type { ClaimEvidence } from './claim-evidence';
import { claimDetail, claimPage } from './claim-intake-data';
import { CustomerApiError } from './client';
import { counterBody, counterResult, type CounterCommand } from './station-counter';
import { organizationTicket, organizationTicketDetail, organizationTicketPage, organizationSupportReceipt } from './organization-support-data';
import { clearStaffInvitation, withStaffInvitation } from './staff-invitation-proof';
import { staffSupportReceipt, supportDetail, supportPage, supportSummary } from './support-ticket-data';
import type { StaffSupportOperation } from './support-ticket-data';

export type PickupAssignmentSelection = Readonly<{
  stationId: string; stationVersion: number; requestId: string; requestVersion: number; courierId: string; operationKey: string;
  replacement?: Readonly<{ previousAssignmentId: string; previousAssignmentVersion: number; reason: string; revoke?: true }>;
}>;
export type StaffSubject = { accountId: string; displayName: string; principalType: 'STAFF'; purpose: 'SUPPORT'; environment: 'LOCAL' | 'TEST' };
export type PricingSubject = { accountId: string; principalType: 'STAFF'; purpose: 'PRICING'; environment: 'LOCAL' | 'TEST'; permissionVersion: string; permissions: { scope: { serviceCode: string; datasetVersion: string; originCode: string; destinationCode: string }; permission: 'TARIFF_PROPOSE' | 'TARIFF_DRAFT' | 'TARIFF_PUBLISH'; version: number }[] };
export type FinanceSubject = { accountId: string; realmId: string; principalType: 'STAFF'; purpose: 'FINANCE'; environment: 'LOCAL' | 'TEST'; permissionVersion: string; permissions: { scope: { kind: 'ORGANIZATION' | 'FACILITY' | 'PERSONAL_OBLIGATION' | 'BUSINESS_OBLIGATION'; id: string; organizationId: string | null }; permission: 'FINANCE_CHARGES_READ'; version: number }[] };
type PurposeSubject<P> = P extends 'PRICING' ? PricingSubject : P extends 'FINANCE' ? FinanceSubject : Omit<StaffSubject, 'purpose'> & { purpose: P };
type State<P = 'SUPPORT'> = Readonly<{ status: 'loading' | 'guest' | 'authenticated'; subject: PurposeSubject<P> | null; error: string | null }>;
type Ports = { fetch: typeof fetch; lock: <T>(work: () => Promise<T>) => Promise<T>; now: () => number; physicalReturnsTest?: boolean };
const id = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const object = (v: unknown): v is Record<string, unknown> => v !== null && typeof v === 'object' && !Array.isArray(v);
const invalid = () => new CustomerApiError('RESPONSE_INVALID');
const requireId = (v: string) => { if (!id(v)) throw new CustomerApiError('VALIDATION_FAILED'); return v; };
const browserLock: Ports['lock'] = work => typeof navigator !== 'undefined' && navigator.locks ? navigator.locks.request('argopost.staff.session', work) : Promise.reject(new CustomerApiError('UNSUPPORTED_BROWSER'));
function staffTransport(ports: Ports, purpose: string, prefix: string, forget: (reason: string) => void) {
  async function request(path: string, method = 'GET', body?: unknown, headers: Record<string, string> = {}) {
    let response: Response;
    try { response = await ports.fetch('/api/v1/' + path, { method, headers: body === undefined ? headers : { ...headers, 'Content-Type': 'application/json' }, body: body === undefined ? undefined : JSON.stringify(body), credentials: 'same-origin', mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(30000) }); }
    catch { throw new CustomerApiError(method === 'GET' ? 'NETWORK_UNAVAILABLE' : 'OUTCOME_UNKNOWN'); }
    const handback = purpose === 'OPERATIONS' && /^ops\/sites\/[^/]+\/handbacks(?:[/?]|$)/.test(path);
    const physicalReturn = purpose === 'OPERATIONS' && /^ops\/sites\/[^/]+\/returns\/[^/]+\/(?:current|complete|receipt|approval-current|approve|approval-receipt|planning\/(?:current|command|receipt))$/.test(path);
    const settlement = purpose === 'FINANCE' && (path.endsWith('/settlements/history') || path.endsWith('/settlements/receipt'));
    const protectedRead = purpose === 'FINANCE' && (path.includes('/reconciliation/') || path.includes('/settlements/')
      || path.startsWith('finance-operations/freight/') || path.includes('/remittances/corrections/'));
    const cashier = (purpose === 'OPERATIONS' && path.includes('/cashier-shifts/'))
      || (purpose === 'FINANCE' && path.includes('/remittances/'));
    if ((protectedRead || cashier || handback || physicalReturn) && response.ok
        && ((protectedRead && response.status !== 200 && !(settlement && response.status === 204))
          || physicalReturn && response.status !== 200 && !(/\/(?:approval-)?receipt$/.test(path) && response.status === 204)
          || !response.headers.get('Cache-Control')?.split(',').some(item => item.trim().toLowerCase() === 'no-store')))
      throw invalid();
    let value: unknown;
    try { const text = await response.text(); if (text.length > 1048576) throw invalid(); if (response.status === 204) { if (text) throw invalid(); } else { const contentType = response.headers.get('Content-Type')?.split(';', 1)[0];if (contentType !== 'application/json' && !(purpose === 'OPERATIONS' && ['application/vnd.argopost.station-cargo.v2+json', 'application/vnd.argopost.ops-sites.v2+json'].includes(headers.Accept) && contentType === headers.Accept)) throw invalid(); value = JSON.parse(text); } }
    catch {
      // An unreadable error body must preserve explicit denials and session expiry.
      if ((purpose === 'OPERATIONS' || protectedRead)
          && (response.status === 401 || response.status === 403)) {
        if (response.status === 401) forget('SESSION_INVALID');
        throw new CustomerApiError(response.status === 401 ? 'SESSION_INVALID' : 'AUTHORITY_REQUIRED', response.status);
      }
      throw new CustomerApiError(method === 'GET' ? 'RESPONSE_INVALID' : 'OUTCOME_UNKNOWN');
    }
    if (!response.ok) { if (response.status === 401) forget('SESSION_INVALID'); const code = object(value) && typeof value.code === 'string' && /^[A-Z_]{1,64}$/.test(value.code) ? value.code : 'REQUEST_REJECTED'; throw new CustomerApiError(code, response.status); }
    return value;
  }
  async function csrf() { const value = await request(prefix + '/csrf'); if (!object(value) || Object.keys(value).length !== 1 || typeof value.csrfToken !== 'string' || value.csrfToken.length < 16 || value.csrfToken.length > 512) throw invalid(); return value.csrfToken; }
  function session(value: unknown) {
    if (!object(value) || Object.keys(value).length !== 3 || !id(value.accountId) || typeof value.accessToken !== 'string' || value.accessToken.length < 100 || value.accessToken.length > 8192 || typeof value.expiresAt !== 'string') throw invalid();
    const expires = Date.parse(value.expiresAt); if (!Number.isFinite(expires) || expires <= ports.now() || expires > ports.now() + 901000) throw invalid();
    return { token: value.accessToken, accountId: value.accountId, expires };
  }
  return { request, csrf, session };
}

/** Fixed Staff purpose. No Customer session, localStorage, public enrollment, or blind command retry. */
export function createStaffClient<P extends 'SUPPORT' | 'OPERATIONS' | 'PRICING' | 'FINANCE' = 'SUPPORT'>(ports: Ports = { fetch: (...args) => fetch(...args), lock: browserLock, now: () => Date.now() }, purpose: P = 'SUPPORT' as P) {
  const prefix = purpose === 'FINANCE' ? 'finance-auth' : purpose === 'PRICING' ? 'pricing-auth' : purpose === 'OPERATIONS' ? 'ops-auth' : 'staff-auth';
  let access: { token: string; accountId: string; expires: number } | undefined;
  let state: State<P> = Object.freeze({ status: 'loading', subject: null, error: null });
  const listeners = new Set<() => void>(); let initialization: Promise<void> | undefined;
  const publish = (next: State<P>) => { state = Object.freeze(next); listeners.forEach(f => f()); };
  const returnCommands = new Map<string, StationReturnCommand>();
  const returnApprovals = new Map<string, ReturnApprovalCommand>();
  const returnPlans = new Map<string, ReturnPlanCommand>();
  let epoch = 0;
  const forget = (error: string | null = null) => { access = undefined; epoch++; returnCommands.clear(); returnApprovals.clear(); returnPlans.clear(); publish({ status: 'guest', subject: null, error }); };
  const { request, csrf, session } = staffTransport(ports, purpose, prefix, forget);
  async function me() {
    if (!access) throw new CustomerApiError('SESSION_INVALID');
    const v = await request(prefix + '/me', 'GET', undefined, { Authorization: 'Bearer ' + access.token });
    if (!object(v) || v.accountId !== access.accountId || v.principalType !== 'STAFF' || v.purpose !== purpose || !['LOCAL', 'TEST'].includes(String(v.environment))) { forget('RESPONSE_INVALID'); throw invalid(); }
    if (purpose === 'PRICING') {
      if (Object.keys(v).length !== 6 || typeof v.permissionVersion !== 'string' || !/^[a-f0-9]{64}$/.test(v.permissionVersion) || !Array.isArray(v.permissions) || v.permissions.length > 128) { forget('RESPONSE_INVALID'); throw invalid(); }
      const seen = new Set<string>();
      for (const p of v.permissions) {
        if (!object(p) || Object.keys(p).length !== 3 || !Number.isSafeInteger(p.version) || Number(p.version) < 1 || !['TARIFF_PROPOSE', 'TARIFF_DRAFT', 'TARIFF_PUBLISH'].includes(String(p.permission)) || !object(p.scope) || Object.keys(p.scope).length !== 4 || !Object.keys(p.scope).every(k => ['serviceCode', 'datasetVersion', 'originCode', 'destinationCode'].includes(k)) || !Object.values(p.scope).every(v => typeof v === 'string' && /^[A-Z0-9_-]{1,64}$/.test(v)) || p.scope.originCode === p.scope.destinationCode) { forget('RESPONSE_INVALID'); throw invalid(); }
        const key = [p.permission, p.scope.serviceCode, p.scope.datasetVersion, p.scope.originCode, p.scope.destinationCode].join(':');
        if (seen.has(key)) { forget('RESPONSE_INVALID'); throw invalid(); } seen.add(key);
      }
    } else if (purpose === 'FINANCE') {
      if (Object.keys(v).length !== 7 || !id(v.realmId) || typeof v.permissionVersion !== 'string' || !/^[a-f0-9]{64}$/.test(v.permissionVersion) || !Array.isArray(v.permissions) || !v.permissions.length || v.permissions.length > 128) { forget('RESPONSE_INVALID'); throw invalid(); }
      const seen = new Set<string>();
      for (const p of v.permissions) {
        if (!object(p) || Object.keys(p).length !== 3 || p.permission !== 'FINANCE_CHARGES_READ' || !Number.isSafeInteger(p.version) || Number(p.version) < 1 || !object(p.scope) || Object.keys(p.scope).length !== 3 || !Object.hasOwn(p.scope, 'organizationId') || !id(p.scope.id)
          || !['ORGANIZATION', 'FACILITY', 'PERSONAL_OBLIGATION', 'BUSINESS_OBLIGATION'].includes(String(p.scope.kind)) || (p.scope.kind === 'FACILITY' ? !id(p.scope.organizationId) : p.scope.organizationId !== null)) { forget('RESPONSE_INVALID'); throw invalid(); }
        const key = [p.scope.kind, p.scope.id, p.scope.organizationId].join(':');
        if (seen.has(key)) { forget('RESPONSE_INVALID'); throw invalid(); } seen.add(key);
      }
    } else if (Object.keys(v).length !== 5 || typeof v.displayName !== 'string' || !v.displayName.trim() || [...v.displayName].length > 160) { forget('RESPONSE_INVALID'); throw invalid(); }
    // A refresh must never carry pending work into another environment, even
    // when both directories use the same account and site identifiers.
    if (purpose === 'OPERATIONS' && state.subject && state.subject.environment !== v.environment) {
      forget('SESSION_INVALID');
      throw new CustomerApiError('SESSION_INVALID', 401);
    }
    publish({ status: 'authenticated', subject: v as PurposeSubject<P>, error: null });
  }
  async function verifySession(value: unknown) {
    access = session(value);
    try { await me(); }
    catch (failure) {
      // A transient /me failure must not leave an unverified token for a retry.
      if (purpose === 'OPERATIONS') access = undefined;
      throw failure;
    }
  }
  async function refresh() { await verifySession(await request(prefix + '/refresh', 'POST', undefined, { 'X-CSRF-Token': await csrf() })); }
  // Capture the operator before waiting for a browser lock. Another tab can
  // change the account used by refresh while this request is waiting.
  function operationsLock<T>(work: (operator: State<P>['subject']) => Promise<T>) {
    const operator = state.subject;
    return ports.lock(() => work(operator));
  }
  function requireOperator(operator: State<P>['subject'] | undefined) {
    if (!operator || operator.accountId !== state.subject?.accountId || operator.environment !== state.subject.environment
        || (access && operator.accountId !== access.accountId)) throw new CustomerApiError('SESSION_INVALID', 401);
  }
  async function currentAccess(operator?: State<P>['subject']) {
    if (purpose === 'OPERATIONS') requireOperator(operator);
    if (!access || access.expires <= ports.now() + 30000) await refresh();
    if (purpose === 'OPERATIONS') requireOperator(operator);
    if (!access) throw new CustomerApiError('SESSION_INVALID');
    return access;
  }
  async function privateLabel(response: Response) {
    if (response.status === 401) forget('SESSION_INVALID');
    if (response.status === 403) throw new CustomerApiError('AUTHORITY_REQUIRED', 403);
    if (!response.ok || response.headers.get('Content-Type')?.split(';',1)[0] !== 'application/pdf'
        || !response.headers.get('Cache-Control')?.includes('no-store')) throw invalid();
    const bytes = new Uint8Array(await response.arrayBuffer());
    if (bytes.length < 5 || bytes.length > 16777216 || new TextDecoder().decode(bytes.slice(0,5)) !== '%PDF-') throw invalid();
    return new Blob([bytes], { type: 'application/pdf' });
  }
  async function authorized<T>(path: string, parse: (v: unknown) => T, method = 'GET', body?: unknown, key?: string, version?: number, intake = false, assignment: boolean | 'pickup' = false, operator?: State<P>['subject']) {
    if (purpose === 'PRICING' && !path.startsWith('pricing-operations/')) throw new CustomerApiError('AUTHORITY_REQUIRED');
    if (purpose === 'FINANCE' && (!path.startsWith('finance-operations/charges') || method !== 'GET')) throw new CustomerApiError('AUTHORITY_REQUIRED');
    const current = await currentAccess(operator);
    const headers: Record<string, string> = { Authorization: 'Bearer ' + current.token };
    if (purpose === 'OPERATIONS' && path === 'ops/sites') headers.Accept = 'application/vnd.argopost.ops-sites.v2+json';
    else if (purpose === 'OPERATIONS' && method === 'GET' && /^ops\/sites\/[a-f0-9-]{36}\/pickup-requests\/[a-f0-9-]{36}\/couriers\?/.test(path)) headers.Prefer = 'pickup-recommendation';
    else if (purpose === 'OPERATIONS' && intake && !/^ops\/sites\/[a-f0-9-]{36}\/(?:pickup-(?:receiving|recoveries)(?:[/?]|$)|pickup-requests(?:\/[a-f0-9-]{36}\/couriers)?(?:\?|$))/.test(path)) headers.Accept = 'application/vnd.argopost.station-cargo.v2+json';
    if (assignment === 'pickup') {
      if (!Number.isSafeInteger(version) || Number(version) < 1) throw new CustomerApiError('VALIDATION_FAILED');
      headers['If-Match'] = '"' + version + '"';
    }
    if (method !== 'GET') {
      headers['X-CSRF-Token'] = await csrf(); headers['Idempotency-Key'] = requireId(key ?? '');
      if (assignment) {
        if (version !== undefined) {
          if (!Number.isSafeInteger(version) || Number(version) < 1) throw new CustomerApiError('VALIDATION_FAILED');
          headers['If-Match'] = '"' + version + '"';
        }
      } else if ((!intake && purpose !== 'PRICING') || version !== undefined) { if (!Number.isSafeInteger(version) || Number(version) < (intake ? 0 : 1)) throw new CustomerApiError('VALIDATION_FAILED'); headers['If-Match'] = '"' + (intake ? 'i' : 'v') + version + '"'; }
    }
    const value = await request(path, method, body, headers);
    try { return parse(value); } catch (e) {
      // A successful write may already be committed even when its DTO is unusable.
      if (method !== 'GET') throw new CustomerApiError('OUTCOME_UNKNOWN');
      if (e instanceof CustomerApiError) throw e;
      throw invalid();
    }
  }
  function requireReturn(operator: State<P>['subject'], owner: ReturnLookup) {
    if (ports.physicalReturnsTest !== true || purpose !== 'OPERATIONS' || operator?.environment !== 'TEST'
        || operator.accountId !== owner.accountId) throw new CustomerApiError('AUTHORITY_REQUIRED');
    if (!validReturnLookup(owner)) throw new CustomerApiError('VALIDATION_FAILED');
    requireOperator(operator);
  }
  function completeReturn(input: StationReturnCommand, lookup: boolean): Promise<ReturnHandoverReceipt | undefined> {
    const command = structuredClone(input), started = epoch;
    return operationsLock(async operator => {
      requireReturn(operator, command.owner);
      if (!validReturnCommand(command) || !id(command.confirmationId)) throw new CustomerApiError('VALIDATION_FAILED');
      const previous = returnCommands.get(command.owner.returnId);
      if (previous && (!lookup || JSON.stringify(previous) !== JSON.stringify(command)) || lookup && !previous)
        throw new CustomerApiError('LOOKUP_REQUIRED');
      const current = await currentAccess(operator), proof = await csrf();
      requireReturn(operator, command.owner);
      if (started !== epoch) throw new CustomerApiError('SESSION_INVALID', 401);
      const { selected, sourceDigest, confirmationId } = command;
      const body = { returnVersion: selected.returnVersion, shipmentId: selected.shipmentId,
        stationVersion: selected.stationVersion, parcelIds: [...selected.parcelIds].sort(), sourceDigest,
        confirmationId, acknowledged: true };
      if (!lookup) returnCommands.set(command.owner.returnId, command);
      try {
        const value = await request('ops/sites/' + selected.stationId + '/returns/' + selected.returnId
          + (lookup ? '/receipt' : '/complete'), 'POST', body,
          { Authorization: 'Bearer ' + current.token, 'X-CSRF-Token': proof, 'Idempotency-Key': command.key });
        requireReturn(operator, command.owner);
        if (started !== epoch) throw new CustomerApiError('SESSION_INVALID', 401);
        if (lookup && value === undefined) return undefined;
        const receipt = parseReturnHandover(value, command.owner, true);
        if (receipt.stage !== 'RETURNED' || receipt.stationId !== selected.stationId
            || receipt.stationVersion !== selected.stationVersion || receipt.confirmationId !== confirmationId) throw invalid();
        returnCommands.delete(command.owner.returnId);
        return receipt;
      } catch (error) {
        if (started === epoch && error instanceof CustomerApiError && [400,403,404].includes(error.status))
          returnCommands.delete(command.owner.returnId);
        throw error;
      }
    });
  }
  return {
    subscribe: (listener: () => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; }, getSnapshot: () => state,
    initialize: () => initialization ??= ports.lock(async () => { try { await refresh(); } catch (e) { forget(e instanceof CustomerApiError ? e.code : 'STAFF_UNAVAILABLE'); } }),
    login: (email: string, password: string) => ports.lock(async () => { forget(); await verifySession(await request(prefix + '/login', 'POST', { email, password }, { 'X-CSRF-Token': await csrf() })); }),
    logout: () => ports.lock(async () => { try { await request(prefix + '/logout', 'POST', undefined, { 'X-CSRF-Token': await csrf() }); } finally { forget(); } }),
    accept: (password: string, key: string, invitationProof?: { proofId: string; token: string }) => ports.lock(async () => { const challenge = await csrf(); if (purpose === 'PRICING' || purpose === 'FINANCE') { if (!invitationProof || !id(invitationProof.proofId) || !/^[A-Za-z0-9_-]{43}$/.test(invitationProof.token)) throw new CustomerApiError('VALIDATION_FAILED'); await request(prefix + '/invitations/accept', 'POST', { ...invitationProof, password }, { 'Idempotency-Key': requireId(key), 'X-CSRF-Token': challenge }); return; } await (purpose === 'OPERATIONS' ? withOperationsInvitation : withStaffInvitation)((proofId, token) => request(prefix + '/invitations/accept', 'POST', { proofId, token, password }, { 'Idempotency-Key': requireId(key), 'X-CSRF-Token': challenge })); if (purpose === 'OPERATIONS') clearOperationsInvitation(); else clearStaffInvitation(); }),
    financeRequest: <T>(path: string, parse: (v: unknown) => T) => ports.lock(() => {
      if (purpose !== 'FINANCE' || !/^finance-operations\/charges(?:\/[a-f0-9-]{36})?(?:\?[A-Za-z0-9_.:%=&-]+)?$/.test(path)) throw new CustomerApiError('AUTHORITY_REQUIRED');
      return authorized(path, parse);
    }),
    pricingRequest: <T>(path: string, parse: (v: unknown) => T, method = 'GET', body?: unknown, key?: string, version?: number) => ports.lock(() => {
      if (purpose !== 'PRICING' || !/^pricing-operations\/(?:tariffs(?:\/[a-f0-9-]{36}(?:\/(?:publication|preview))?)?(?:\?page=\d+(?:&serviceCode=ROAD_(?:ECO|EXPRESS))?|\?serviceCode=ROAD_(?:ECO|EXPRESS))?|tariff-receipts\/[a-f0-9-]{36}\?operation=(?:CREATE|UPDATE|PUBLISH)(?:&serviceCode=ROAD_(?:ECO|EXPRESS))?)$/.test(path)) throw new CustomerApiError('AUTHORITY_REQUIRED');
      return authorized(path, parse, method, body, key, version);
    }),
    returnPlanningPending: (action: string) => {
      const command = returnPlans.get(action);
      return command?.accountId === state.subject?.accountId ? structuredClone(command) : undefined;
    },
    returnPlanning: (input: ReturnPlanSelection, selection: { manifestId: string | null; afterManifest: string | null }) => {
      const owner = structuredClone(input), selected = structuredClone(selection), started = epoch;
      return operationsLock(async operator => {
        function current() {
          if (ports.physicalReturnsTest !== true || purpose !== 'OPERATIONS' || operator?.environment !== 'TEST'
              || operator.accountId !== owner.accountId) throw new CustomerApiError('AUTHORITY_REQUIRED');
          if (!validReturnPlanSelection(owner) || selected.manifestId !== null && !id(selected.manifestId)
              || selected.afterManifest !== null && !id(selected.afterManifest)) throw new CustomerApiError('VALIDATION_FAILED');
          requireOperator(operator); if (started !== epoch) throw new CustomerApiError('SESSION_INVALID', 401);
        }
        current(); if (returnPlans.has(owner.returnId)) throw new CustomerApiError('LOOKUP_REQUIRED');
        const access = await currentAccess(operator), proof = await csrf(); current();
        const value = await request('ops/sites/' + owner.stationId + '/returns/' + owner.returnId + '/planning/current', 'POST',
          { returnVersion: 2, shipmentId: owner.shipmentId, ...selected }, { Authorization: 'Bearer ' + access.token, 'X-CSRF-Token': proof });
        current(); return parseReturnPlan(value, owner);
      });
    },
    returnPlanningCommand: (input: ReturnPlanCommand, lookup = false) => {
      const command = structuredClone(input), started = epoch;
      return operationsLock(async operator => {
        function current() {
          if (ports.physicalReturnsTest !== true || purpose !== 'OPERATIONS' || operator?.environment !== 'TEST'
              || operator.accountId !== command.accountId) throw new CustomerApiError('AUTHORITY_REQUIRED');
          if (!validReturnPlanCommand(command)) throw new CustomerApiError('VALIDATION_FAILED');
          requireOperator(operator); if (started !== epoch) throw new CustomerApiError('SESSION_INVALID', 401);
        }
        current(); const previous = returnPlans.get(command.returnId);
        if (previous && (!lookup || JSON.stringify(previous) !== JSON.stringify(command)) || lookup && !previous)
          throw new CustomerApiError('LOOKUP_REQUIRED');
        const access = await currentAccess(operator), proof = await csrf(); current();
        if (!lookup) returnPlans.set(command.returnId, command);
        try {
          const value = await request('ops/sites/' + command.stationId + '/returns/' + command.returnId + '/planning/' + (lookup ? 'receipt' : 'command'), 'POST',
            { returnVersion: 2, shipmentId: command.shipmentId, ...command.command, acknowledged: true },
            { Authorization: 'Bearer ' + access.token, 'X-CSRF-Token': proof, 'Idempotency-Key': command.key, 'If-Match': '"i' + command.version + '"' });
          current(); if (lookup && value === undefined) return undefined;
          const saved = parseReturnPlanReceipt(value, command); returnPlans.delete(command.returnId); return saved;
        } catch (error) {
          if (started === epoch && error instanceof CustomerApiError && [400,403,404,409,412].includes(error.status)) returnPlans.delete(command.returnId);
          throw error;
        }
      });
    },
    returnApprovalPending: (action: string) => {
      const command = returnApprovals.get(action);
      return command?.accountId === state.subject?.accountId ? structuredClone(command) : undefined;
    },
    returnApproval: (input: ReturnApprovalSelection, operation: 'current' | 'approve' | 'receipt', key?: string) => {
      const selected = { accountId: input.accountId, stationId: input.stationId, returnId: input.returnId }, started = epoch;
      return operationsLock(async operator => {
        function current() {
          if (ports.physicalReturnsTest !== true || purpose !== 'OPERATIONS' || operator?.environment !== 'TEST'
              || operator.accountId !== selected.accountId) throw new CustomerApiError('AUTHORITY_REQUIRED');
          if (![selected.accountId,selected.stationId,selected.returnId].every(id)
              || !['current','approve','receipt'].includes(operation)
              || operation === 'current' && key !== undefined || operation !== 'current' && !id(key)) throw new CustomerApiError('VALIDATION_FAILED');
          requireOperator(operator);
          if (started !== epoch) throw new CustomerApiError('SESSION_INVALID', 401);
        }
        current();
        const previous = returnApprovals.get(selected.returnId);
        if (previous && operation !== 'receipt' || operation === 'receipt' && (!previous || previous.key !== key
            || previous.stationId !== selected.stationId || previous.accountId !== selected.accountId)) throw new CustomerApiError('LOOKUP_REQUIRED');
        const access = await currentAccess(operator), proof = await csrf(); current();
        const headers: Record<string,string> = { Authorization: 'Bearer ' + access.token, 'X-CSRF-Token': proof };
        if (operation !== 'current') headers['Idempotency-Key'] = requireId(key ?? '');
        if (operation === 'approve') returnApprovals.set(selected.returnId, { ...selected, key: requireId(key ?? '') });
        try {
          const value = await request('ops/sites/' + selected.stationId + '/returns/' + selected.returnId
            + '/' + (operation === 'approve' ? 'approve' : 'approval-' + operation), 'POST',
            operation === 'current' ? { requestVersion: 1 } : { requestVersion: 1, acknowledged: true }, headers);
          current();
          if (value === undefined && operation === 'receipt') return undefined;
          const result = parseReturnApproval(value, selected.returnId);
          if (operation !== 'current' && result.status !== 'APPROVED') throw invalid();
          if (result.status === 'APPROVED') returnApprovals.delete(selected.returnId);
          return result;
        } catch (error) {
          if (started === epoch && error instanceof CustomerApiError && [400,403,404].includes(error.status)) returnApprovals.delete(selected.returnId);
          throw error;
        }
      });
    },
    returnHandoverPending: (action: string) => {
      const command = returnCommands.get(action);
      return command?.owner.accountId === state.subject?.accountId ? structuredClone(command) : undefined;
    },
    returnHandoverCurrent: (input: ReturnLookup, site: string) => {
      const owner = structuredClone(input), started = epoch;
      return operationsLock(async operator => {
        requireReturn(operator, owner);
        if (!id(site)) throw new CustomerApiError('VALIDATION_FAILED');
        if (returnCommands.has(owner.returnId)) throw new CustomerApiError('LOOKUP_REQUIRED');
        const current = await currentAccess(operator), proof = await csrf();
        requireReturn(operator, owner);
        if (started !== epoch) throw new CustomerApiError('SESSION_INVALID', 401);
        const value = await request('ops/sites/' + site + '/returns/' + owner.returnId + '/current',
          'POST', { shipmentId: owner.shipmentId }, { Authorization: 'Bearer ' + current.token, 'X-CSRF-Token': proof });
        requireReturn(operator, owner);
        if (started !== epoch) throw new CustomerApiError('SESSION_INVALID', 401);
        const result = parseReturnHandover(value, owner, false);
        if (result.stationId !== site || result.canConfirmRecipient) throw invalid();
        return result;
      });
    },
    returnHandoverComplete: (input: StationReturnCommand) => completeReturn(input, false),
    returnHandoverReceipt: (input: StationReturnCommand) => completeReturn(input, true),
    operationsRequest: <T>(path: string, parse: (v: unknown) => T, method = 'GET', body?: unknown, key?: string, version?: number) => operationsLock(operator => {
      if (purpose !== 'OPERATIONS' || !/^ops\/sites(?:\/[a-f0-9-]{36}(?:\/.*)?)?$/.test(path)) throw new CustomerApiError('AUTHORITY_REQUIRED');
      return authorized(path, parse, method, body, key, version, true, false, operator);
    }),
    pickupAssignmentRequest: <T>({ stationId, requestId, courierId, operationKey, stationVersion, requestVersion, replacement }: PickupAssignmentSelection,
      parse: (value: unknown) => T, method: 'POST' | 'GET') => operationsLock(operator => {
      if (purpose !== 'OPERATIONS' || (method !== 'POST' && method !== 'GET')) throw new CustomerApiError('AUTHORITY_REQUIRED');
      if (![stationId, requestId, courierId, operationKey].every(id)
        || !Number.isSafeInteger(stationVersion) || stationVersion < 1
        || !Number.isSafeInteger(requestVersion) || requestVersion < 1) throw new CustomerApiError('VALIDATION_FAILED');
      const base = 'ops/sites/' + stationId + '/pickup-requests/' + requestId + '/assignments';
      if (replacement !== undefined) {
        if (replacement.revoke !== undefined && (replacement.revoke !== true || operator?.environment !== 'TEST'))
          throw new CustomerApiError('AUTHORITY_REQUIRED', 403);
        const { previousAssignmentId, previousAssignmentVersion, reason } = replacement;
        if (!id(previousAssignmentId) || !Number.isSafeInteger(previousAssignmentVersion)
          || previousAssignmentVersion < 1 || previousAssignmentVersion >= Number.MAX_SAFE_INTEGER
          || typeof reason !== 'string' || !reason || reason !== reason.trim() || [...reason].length > 250
          || /[\p{Cc}\p{Cs}]/u.test(reason)) throw new CustomerApiError('VALIDATION_FAILED');
        // Both requests need the same private body. The lookup route cannot write an assignment.
        const path = base + (replacement.revoke ? '/revoke' : '/reassign') + (method === 'POST' ? '' : '/lookup');
        return authorized(path, parse, 'POST', { stationVersion, courierId, previousAssignmentId, previousAssignmentVersion, reason },
          operationKey, requestVersion, false, 'pickup', operator);
      }
      if (method === 'POST') return authorized(base, parse, method, { stationVersion, courierId }, operationKey, requestVersion, false, 'pickup', operator);
      const query = new URLSearchParams({ stationVersion: String(stationVersion), courierId });
      return authorized(base + '/commands/' + operationKey + '?' + query, parse, method, undefined, undefined, requestVersion, false, 'pickup', operator);
    }),
    handbackScan: (input: HandbackScan, action: 'scans' | 'recovery') => operationsLock(async operator => {
      if (purpose !== 'OPERATIONS' || operator?.environment !== 'TEST' || operator.accountId !== input.operator)
        throw new CustomerApiError('AUTHORITY_REQUIRED');
      if (action !== 'scans' && action !== 'recovery') throw new CustomerApiError('VALIDATION_FAILED');
      const body = scanBody(input);
      const result = await authorized('ops/sites/' + input.station + '/handbacks/' + action, scanReceipt,
        'POST', body, input.key, undefined, false, true, operator);
      requireOperator(operator);
      return result;
    }),
    handbackConfirmation: (input: HandbackConfirmation, action: 'confirm' | 'recovery') => operationsLock(async operator => {
      if (purpose !== 'OPERATIONS' || operator?.environment !== 'TEST' || operator.accountId !== input.operator)
        throw new CustomerApiError('AUTHORITY_REQUIRED');
      if (action !== 'confirm' && action !== 'recovery') throw new CustomerApiError('VALIDATION_FAILED');
      const body = confirmationBody(input);
      const result = await authorized('ops/sites/' + input.station + '/handbacks/' + action,
        value => stationReceipt(value, body.scanIds.length),
        'POST', body, input.key, undefined, false, true, operator);
      requireOperator(operator);
      return result;
    }),
    handbackRead: <T>(site: string, selection: string | { after: string; stationVersion: number } | undefined,
      parse: (v: unknown) => T) => operationsLock(async operator => {
      if (purpose !== 'OPERATIONS' || operator?.environment !== 'TEST') throw new CustomerApiError('AUTHORITY_REQUIRED');
      if (!id(site)) throw new CustomerApiError('VALIDATION_FAILED');
      let path = 'ops/sites/' + site + '/handbacks';
      if (typeof selection === 'string') {
        if (!id(selection)) throw new CustomerApiError('VALIDATION_FAILED');
        path += '/' + selection;
      } else if (selection !== undefined) {
        if (!selection || !id(selection.after) || !Number.isSafeInteger(selection.stationVersion) || selection.stationVersion < 1)
          throw new CustomerApiError('VALIDATION_FAILED');
        path += '?after=' + selection.after + '&stationVersion=' + selection.stationVersion;
      }
      const result = await authorized(path, parse, 'GET', undefined, undefined, undefined, false, false, operator);
      requireOperator(operator);
      return result;
    }),
    deliveryAssignmentRequest: <T>(path: string, parse: (v: unknown) => T, method = 'GET', body?: unknown, key?: string, version?: number) => operationsLock(operator => {
      const match = /^ops\/sites\/([a-f0-9-]{36})\/(delivery-assignments|delivery-assignment-candidates)(?:\/([a-f0-9-]{36})(?:\/(reassign|revoke))?)?(?:\?([A-Za-z0-9_.:%=&-]+))?$/.exec(path);
      if (purpose !== 'OPERATIONS' || !match || !id(match[1]) || match[3] !== undefined && !id(match[3])
        || !['GET', 'POST'].includes(method) || match[2] === 'delivery-assignment-candidates' && (method !== 'GET' || match[3] !== undefined)
        || method === 'GET' && match[4] !== undefined || method === 'POST' && (match[5] !== undefined || (match[3] !== undefined) !== (match[4] !== undefined))) throw new CustomerApiError('AUTHORITY_REQUIRED');
      if (method === 'POST' && (match[4] ? !Number.isSafeInteger(version) || Number(version) < 1 : version !== undefined)) throw new CustomerApiError('VALIDATION_FAILED');
      return authorized(path, parse, method, body, key, version, false, true, operator);
    }),
    deliveryReattemptRequest: <T>(site: string, assignment: string, version: number, key: string,
        body: { parcelId: string; shipmentId: string }, lookup: boolean, parse: (value: unknown) => T) => operationsLock(operator => {
      if (purpose !== 'OPERATIONS' || operator?.environment !== 'TEST' || !id(site) || !id(assignment) || typeof lookup !== 'boolean'
          || !Number.isSafeInteger(version) || version < 1 || !id(key)
          || !body || Object.keys(body).length !== 2 || !id(body.parcelId) || !id(body.shipmentId))
        throw new CustomerApiError('VALIDATION_FAILED');
      return authorized('ops/sites/' + site + '/delivery-assignments/' + assignment + '/reattempt' + (lookup ? '/receipt' : ''),
        parse, 'POST', body, key, version, false, true, operator);
    }),
    cashierShiftRequest: <T>(site: string, action: 'candidates' | 'list' | 'history' | 'confirm' | 'receipt',
        body: unknown, parse: (value: unknown) => T, key?: string) => operationsLock(async operator => {
      if (purpose !== 'OPERATIONS' || operator?.environment !== 'TEST' || !id(site)
          || !['candidates','list','history','confirm','receipt'].includes(action)
          || (key !== undefined) !== (action === 'confirm' || action === 'receipt')) throw new CustomerApiError('AUTHORITY_REQUIRED');
      const current = await currentAccess(operator);
      const headers: Record<string,string> = { Authorization: 'Bearer ' + current.token, 'X-CSRF-Token': await csrf() };
      if (key !== undefined) headers['Idempotency-Key'] = requireId(key);
      requireOperator(operator);
      const value = await request('ops/sites/' + site + '/cashier-shifts/' + action, 'POST', body, headers);
      requireOperator(operator);
      return parse(value);
    }),
    deliveryReleaseRequest: <T>(path: string, parse: (value: unknown) => T, method = 'GET', body?: unknown, key?: string, version?: number) => operationsLock(operator => {
      const match = /^ops\/sites\/([a-f0-9-]{36})\/delivery-assignments\/([a-f0-9-]{36})\/release(?:\/(scans|confirm))?$/.exec(path);
      if (purpose !== 'OPERATIONS' || !match || !id(match[1]) || !id(match[2]) || !['GET', 'POST'].includes(method)
        || method === 'GET' && (match[3] !== undefined || body !== undefined || key !== undefined || version !== undefined)
        || method === 'POST' && match[3] === undefined) throw new CustomerApiError('AUTHORITY_REQUIRED');
      if (method === 'POST' && (!Number.isSafeInteger(version) || Number(version) < 1)) throw new CustomerApiError('VALIDATION_FAILED');
      return authorized(path, parse, method, body, key, version, false, true, operator);
    }),
    stationCounter: async (site: string, transaction: string, input: CounterCommand, recover = false) => {
      const step = structuredClone(input);
      const payload = counterBody(step, requireId);
      const key = requireId(step.key);
      const path = 'ops/sites/' + requireId(site) + '/counter/' + requireId(transaction) + '/';
      return operationsLock(async operator => {
        if (purpose !== 'OPERATIONS' || operator?.environment !== 'TEST') throw new CustomerApiError('AUTHORITY_REQUIRED');
        const current = await currentAccess(operator);
        const headers: Record<string,string> = { Authorization: 'Bearer ' + current.token, 'X-CSRF-Token': await csrf(),
          'Idempotency-Key': key, 'If-Match': step.action === 'revision' ? '"i0"' : '"i1"' };
        if (recover) headers['X-Counter-Operation'] = step.action;
        const result = await request(path + (recover ? 'receipt' : step.action), 'POST', payload, headers);
        requireOperator(operator);
        return counterResult(step, result, id);
      });
    },
    counterLabel: (site: string, transaction: string, paymentKey: string) => operationsLock(async operator => {
      if (purpose !== 'OPERATIONS' || operator?.environment !== 'TEST') throw new CustomerApiError('AUTHORITY_REQUIRED');
      const path = '/api/v1/ops/sites/' + requireId(site) + '/counter/' + requireId(transaction) + '/labels';
      const body = JSON.stringify({ paymentKey: requireId(paymentKey) });
      const current = await currentAccess(operator);
      const pdf = await privateLabel(await ports.fetch(path, { method: 'POST', body, credentials: 'same-origin',
        headers: { Authorization: 'Bearer ' + current.token, 'X-CSRF-Token': await csrf(), 'If-Match': '"i1"', 'Content-Type': 'application/json' },
        mode: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(30000) }));
      requireOperator(operator);
      return pdf;
    }),
    operationsLabel: (site: string, shipment: string) => operationsLock(async operator => {
      if (purpose !== 'OPERATIONS') throw new CustomerApiError('AUTHORITY_REQUIRED');requireId(site);requireId(shipment);
      const current = await currentAccess(operator);
      const response = await ports.fetch('/api/v1/ops/sites/' + site + '/shipments/' + shipment + '/labels.pdf', { headers: { Authorization: 'Bearer ' + current.token }, credentials: 'same-origin', redirect: 'error', cache: 'no-store', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(30000) });
      return privateLabel(response);
    }),
    claimEvidence: (org: string, intake: string) => ports.lock(() => { requireId(org); return authorized('support-operations/organization-claim-intakes/' + requireId(intake) + '/evidence', v => claimEvidenceList(v, intake)); }),
    downloadClaimEvidence: (org: string, metadata: ClaimEvidence) => ports.lock(async () => { if (purpose === 'PRICING' || purpose === 'FINANCE') throw new CustomerApiError('AUTHORITY_REQUIRED'); requireId(org); if (!access || access.expires <= ports.now() + 30000) await refresh(); if (!access) throw new CustomerApiError('SESSION_INVALID'); try { const result = await evidenceTransfer(ports.fetch, '/api/v1/support-operations/organization-claim-intakes/' + requireId(metadata.intakeId) + '/evidence/' + requireId(metadata.id), access.token, metadata); if (!(result instanceof Blob)) throw invalid(); return result; } catch (e) { if (e instanceof CustomerApiError && e.status === 401) forget('SESSION_INVALID'); throw e; } }),
    claimIntakes: (org: string, ticket: string, page = 0) => ports.lock(() => { requireId(org); requireId(ticket); if (!Number.isSafeInteger(page) || page < 0 || page > 100000) throw new CustomerApiError('VALIDATION_FAILED'); return authorized('support-operations/organization-cases/' + ticket + '/claim-intakes?page=' + page, v => claimPage(v, org, ticket, page)); }),
    claimIntake: (org: string, id: string) => ports.lock(() => authorized('support-operations/organization-claim-intakes/' + requireId(id), v => claimDetail(v, requireId(org), id))),
    commandClaim: (org: string, id: string, action: string, message: string, version: number, key: string) => ports.lock(() => { if (!['BEGIN_REVIEW', 'REQUEST_INFORMATION', 'CLOSE_WITHOUT_DECISION'].includes(action)) throw new CustomerApiError('VALIDATION_FAILED'); return authorized('support-operations/organization-claim-intakes/' + requireId(id) + '/commands', v => claimDetail(v, requireId(org), id), 'POST', { action, message }, key, version); }),
    supportInbox: (organization: string | null, page: number, filters: {
      box: 'MINE' | 'UNASSIGNED'; state?: string; category?: string; code?: string; shipmentId?: string; deadline?: string; linked?: 'CLAIM' | 'SHIPMENT';
    }) => ports.lock(() => {
      if (purpose !== 'SUPPORT') throw new CustomerApiError('AUTHORITY_REQUIRED');
      if (!Number.isSafeInteger(page) || page < 0 || page > 100000 || !['MINE', 'UNASSIGNED'].includes(filters.box)
        || (filters.code && !/^(?:AP-(?:OS)?T-)?[0-9a-f]{4,32}$/i.test(filters.code))) throw new CustomerApiError('VALIDATION_FAILED');
      const query = new URLSearchParams({ page: String(page), size: '20', box: filters.box });
      if (organization !== null) query.set('organizationId', requireId(organization));
      for (const key of ['category', 'state', 'deadline', 'code', 'linked'] as const) if (filters[key]) query.set(key, filters[key]);
      if (filters.shipmentId) query.set('shipmentId', requireId(filters.shipmentId));
      return authorized('support-operations/' + (organization ? 'organization-queue?' : 'queue?') + query, value => {
        if (!value || typeof value !== 'object' || !('total' in value) || typeof value.total !== 'number' || !Number.isSafeInteger(value.total) || value.total < 0) throw invalid();
        const { total, ...data } = value;
        const result = organization ? organizationTicketPage(data, organization, page) : supportPage(data, page);
        if (result.items.length !== Math.max(0, Math.min(20, total - page * 20)) || result.hasNext !== (total > (page + 1) * 20)
          || result.items.some(t => (filters.box === 'UNASSIGNED' && t.state !== 'NEW') || (filters.shipmentId && t.shipmentId !== filters.shipmentId)
            || (filters.category && t.category !== filters.category) || ('internalAssigneeAccountId' in t && t.internalAssigneeAccountId !== null))) throw invalid();
        return { ...result, total };
      });
    }),
    organizationSupportQueue: (org: string, page = 0) => ports.lock(() => { requireId(org); if (!Number.isSafeInteger(page) || page < 0 || page > 100000) throw new CustomerApiError('VALIDATION_FAILED'); return authorized('support-operations/organization-queue?organizationId=' + org + '&page=' + page + '&size=20', v => organizationTicketPage(v, org, page)); }),
    organizationSupportCase: (org: string, target: string) => ports.lock(() => authorized('support-operations/organization-cases/' + requireId(target), v => organizationTicketDetail(v, requireId(org), target, true))),
    assignOrganizationSupportCase: (org: string, target: string, assignee: string, version: number, key: string) => ports.lock(() => authorized('support-operations/organization-cases/' + requireId(target) + '/assignments', v => { const t = organizationTicket(v, requireId(org)); if (t.id !== target) throw invalid(); return t; }, 'POST', { assigneeAccountId: requireId(assignee) }, key, version)),
    commandOrganizationSupportCase: (org: string, target: string, action: string, message: string, version: number, key: string) => ports.lock(() => { if (!['START', 'REPLY', 'REQUEST_INFORMATION', 'RESOLVE', 'REOPEN'].includes(action)) throw new CustomerApiError('VALIDATION_FAILED'); return authorized('support-operations/organization-cases/' + requireId(target) + (action === 'REPLY' ? '/replies' : '/transitions'), v => organizationTicketDetail(v, requireId(org), target, true), 'POST', action === 'REPLY' ? { message } : { action, message }, key, version); }),
    organizationCarrierSupportReceipt: (op: 'CARRIER_ASSIGN' | 'CARRIER_REPLY' | 'CARRIER_TRANSITION', key: string) => ports.lock(() => { if (!['CARRIER_ASSIGN', 'CARRIER_REPLY', 'CARRIER_TRANSITION'].includes(op)) throw new CustomerApiError('VALIDATION_FAILED'); return authorized('support-operations/organization-receipts/' + op + '/' + requireId(key), organizationSupportReceipt); }),
    readSupportReceipt: (operation: StaffSupportOperation, key: string) => ports.lock(() => {
      if (purpose !== 'SUPPORT') throw new CustomerApiError('AUTHORITY_REQUIRED');
      if (!['ASSIGN', 'TRANSITION'].includes(operation)) throw new CustomerApiError('VALIDATION_FAILED');
      requireId(key);
      return authorized('support-operations/receipts/' + operation + '/' + key, value => staffSupportReceipt(value, operation));
    }),
    readSupportQueue: (page = 0) => ports.lock(() => { if (!Number.isSafeInteger(page) || page < 0 || page > 100000) throw new CustomerApiError('VALIDATION_FAILED'); return authorized('support-operations/queue?page=' + page + '&size=20', v => supportPage(v, page)); }),
    readSupportCase: (target: string) => ports.lock(() => authorized('support-operations/cases/' + requireId(target), v => { const d = supportDetail(v, true); if (d.ticket.id !== target) throw invalid(); return d; })),
    assignSupportCase: (target: string, assignee: string, version: number, key: string) => ports.lock(() => authorized('support-operations/cases/' + requireId(target) + '/assignments', v => { const s = supportSummary(v); if (s.id !== target) throw invalid(); return s; }, 'POST', { assigneeAccountId: requireId(assignee) }, key, version)),
    transitionSupportCase: (target: string, action: string, message: string, version: number, key: string) => ports.lock(() => { if (!['START', 'REPLY', 'REQUEST_INFORMATION', 'RESOLVE', 'REOPEN'].includes(action)) throw new CustomerApiError('VALIDATION_FAILED'); return authorized('support-operations/cases/' + requireId(target) + '/transitions', v => { const d = supportDetail(v, true); if (d.ticket.id !== target) throw invalid(); return d; }, 'POST', { action, message }, key, version); }),
  };
}
export const staffClient = createStaffClient();

/** Same FINANCE sign-in as the cashier desk. A session alone cannot admit an organization read. */
export const financePorts: Ports = { fetch: (...args) => fetch(...args), now: () => Date.now(),
  lock: work => navigator.locks ? navigator.locks.request('argopost.finance.session', work) : Promise.reject(new CustomerApiError('UNSUPPORTED_BROWSER')) };

export function reconciliationSession(organization: string, ports: Ports = financePorts, personal = false) {
  const path = (personal ? 'finance-operations/beneficiaries/' : 'finance-operations/organizations/') + requireId(organization);
  const assignedKey = (key?: string) => key === undefined ? crypto.randomUUID() : requireId(key);
  let access: { token: string; expires: number; accountId: string } | undefined;
  const { request, csrf, session } = staffTransport(ports, 'FINANCE', 'finance-auth', () => { access = undefined; });
  let reviewed: ReconciliationPreview | undefined;
  let estimate: SettlementPreview | undefined;
  type Command = { key: string; account: string; summary: ReconciliationPreview };
  let history: Settlement | undefined;
  type Instruction = SettlementCommand & { key: string; account: string; receiptId?: string };
  // Only the same signed-in account can look up its unresolved command in this tab.
  const pending = new Map<string,Command | Instruction>();
  type Reference = { account: string; key: string; original: ReviewInstruction };
  const references = new Map<string,Reference>();
  function ownReference() { return access && access.expires > ports.now() ? references.get(access.accountId) : undefined; }
  function sendReference(command: Reference, lookup: boolean) {
    const issued = access;
    let sent = false, received = false;
    return ports.lock(async () => {
      const current = () => {
        if (!issued || access !== issued || issued.expires <= ports.now() || issued.accountId !== command.account)
          throw new CustomerApiError('SESSION_INVALID', 401);
        if (references.get(command.account) !== command || pending.has(command.account)) throw invalid();
        return issued;
      };
      current();
      const proof = await csrf();
      current();
      const original = command.original;
      const target = original.kind === 'FREIGHT'
        ? 'finance-operations/freight/' + original.input.obligationId + '/' + (lookup ? 'receipt' : 'approve')
        : original.kind === 'RESOLVE' ? path + '/reconciliation/exceptions/' + (lookup ? 'receipt' : 'resolve')
        : path + '/reconciliation/' + (original.kind === 'CONTROL' ? 'controls/' : 'review-evidence/') + (lookup ? 'receipt' : 'record');
      const body = original.kind === 'FREIGHT'
        ? { reviewId: original.input.reviewId, reviewRevision: original.input.reviewRevision } : original.input;
      sent = true;
      const result = await request(target, 'POST', body, { Authorization: 'Bearer ' + current().token,
        'X-CSRF-Token': proof, 'Idempotency-Key': command.key });
      // Expiry after a successful POST must still allow the same actor to recover the original.
      received = true;
      current();
      const receipt = reviewReceipt(result, original.kind, original.kind === 'RESOLVE' ? original.input.caseId : undefined);
      references.delete(command.account);
      return receipt;
    }).catch(error => {
      if (!lookup && !received && references.get(command.account) === command && (!sent || (error instanceof CustomerApiError
        && [400,401,403,409].includes(error.status)))) references.delete(command.account);
      throw error;
    });
  }
  function ownPending() {
    return access && access.expires > ports.now() ? pending.get(access.accountId) : undefined;
  }
  function send<T>(view: HistoryView | 'preview' | 'close' | 'receipt' | 'settlement' | 'settlementPreview'
    | 'PREPARE' | 'APPROVE' | 'PAYOUT' | 'settlementReceipt', body: object,
    decode: (value: unknown) => T, command?: Command | Instruction, beforeSend?: () => void) {
    estimate = undefined;
    history = undefined;
    const issued = access;
    return ports.lock(async () => {
      const current = () => {
        if (!issued || issued !== access || issued.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
        return issued;
      };
      current();
      const proof = await csrf();
      const actor = current();
      if (command && (actor.accountId !== command.account || command !== pending.get(actor.accountId))) throw invalid();
      beforeSend?.();
      const target = view === 'settlement' ? '/settlements/history'
        : view === 'PREPARE' || view === 'APPROVE' || view === 'PAYOUT' ? '/settlements/' + view.toLowerCase()
        : view === 'settlementReceipt' ? '/settlements/receipt'
        : view === 'settlementPreview' ? '/settlements/preview' : '/reconciliation/' + view;
      const result = await request(path + target, 'POST', body, {
        Authorization: 'Bearer ' + current().token, 'X-CSRF-Token': proof,
        ...(command ? { 'Idempotency-Key': command.key } : {}),
      });
      current();
      return decode(result);
    });
  }
  function submitSettlement(command: Instruction, lookup: boolean) {
    const { businessDate, periodId, sourceDigest } = command.data;
    const original = command.action === 'PREPARE' ? { businessDate, periodId, sourceDigest }
      : { settlementId: command.data.settlementId, previousId: command.data.events.at(-1)!.reference,
        revision: command.data.events.length, sourceDigest };
    let sent = false;
    reviewed = undefined;
    return send(lookup ? 'settlementReceipt' : command.action,
      lookup ? { ...original, action: command.action } : original, result => {
        // 204 is unresolved. Even a valid lookup must never resubmit the write.
        if (lookup && result === undefined) return null;
        const receipt = settlementReceipt(result, command);
        if (pending.get(command.account) !== command || (command.receiptId && command.receiptId !== receipt.receiptId)) throw invalid();
        if (receipt.stage === 'PAYOUT_REQUESTED') command.receiptId = receipt.receiptId;
        else pending.delete(command.account);
        return receipt;
      }, command, () => { sent = true; }).catch(error => {
        if (!lookup && pending.get(command.account) === command && (!sent || (error instanceof CustomerApiError
            && [400,401,403,409].includes(error.status)))) pending.delete(command.account);
        throw error;
      });
  }
  function submit(view: 'close' | 'receipt', command: Command) {
    const { businessDate, snapshotDigest } = command.summary;
    let sent = false;
    const original = { businessDate, snapshotDigest };
    return send<Period>(view, original, result => {
      const receipt = closeReceipt(result, command.summary);
      if (pending.get(command.account) !== command) throw invalid();
      pending.delete(command.account);
      return receipt;
    }, command, () => { sent = true; }).catch(error => {
      // An ambiguous transport failure must keep the original binding for a read-only lookup.
      if (view === 'close' && pending.get(command.account) === command && (!sent || (error instanceof CustomerApiError
          && [400,401,403,409].includes(error.status)))) pending.delete(command.account);
      throw error;
    });
  }
  return {
    pendingReview: () => ownReference()?.original,
    confirmReview: (input: ReviewInstruction, originalKey: string) => {
      if (!access || access.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
      if (pending.has(access.accountId) || ownReference()) throw invalid();
      const command: Reference = { account: access.accountId, key: requireId(originalKey), original: reviewInstruction(input) };
      references.set(command.account, command);
      return sendReference(command, false);
    },
    recoverReview: () => {
      const command = ownReference();
      if (!command) throw invalid();
      return sendReference(command, true);
    },
    lookupReview: (input: ReviewInstruction, originalKey: string) => {
      if (!access || access.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
      if (pending.has(access.accountId) || ownReference()) throw invalid();
      const command: Reference = { account: access.accountId, key: requireId(originalKey), original: reviewInstruction(input) };
      references.set(command.account, command);
      // An independent read has no uncertain write to preserve on failure.
      return sendReference(command, true).finally(() => {
        if (references.get(command.account) === command) references.delete(command.account);
      });
    },
    start: (credentials?: { email: string; password: string }) => ports.lock(async () => {
      access = undefined;
      reviewed = undefined;
      estimate = undefined;
      history = undefined;
      access = session(await request('finance-auth/' + (credentials ? 'login' : 'refresh'), 'POST', credentials,
        { 'X-CSRF-Token': await csrf() }));
      return access.expires;
    }),
    settlementPreview: (date: string) => {
      if (!businessDate(date)) throw new CustomerApiError('VALIDATION_FAILED');
      reviewed = undefined;
      return send('settlementPreview', { businessDate: date }, value => {
        estimate = settlementPreview(value, date);
        return estimate;
      });
    },
    pendingSettlement: () => {
      const item = ownPending();
      return item && 'action' in item ? { date: item.data.businessDate, action: item.action } : undefined;
    },
    prepareSettlement: (summary: SettlementPreview, key?: string) => {
      if (!access || access.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
      if (pending.has(access.accountId) || ownReference() || !estimate || estimate !== summary || BigInt(estimate.netVnd) < 0n) throw invalid();
      const command: Instruction = { key: assignedKey(key), account: access.accountId, data: estimate, action: 'PREPARE' };
      pending.set(command.account, command);
      return submitSettlement(command, false);
    },
    advanceSettlement: (action: 'APPROVE' | 'PAYOUT', data: Settlement, key?: string) => {
      if (!access || access.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
      if (pending.has(access.accountId) || ownReference() || !history || history !== data
          || (action === 'APPROVE' ? data.events.at(-1)?.stage !== 'PREPARED'
            : action !== 'PAYOUT' || data.events.at(-1)?.stage !== 'APPROVED' || data.netVnd === '0')) throw invalid();
      const command: Instruction = { key: assignedKey(key), account: access.accountId, data, action };
      pending.set(command.account, command);
      return submitSettlement(command, false);
    },
    recoverSettlement: () => {
      const original = ownPending();
      if (!original || !('action' in original)) throw invalid();
      return submitSettlement(original, true);
    },
    settlement: (date: string) => {
      if (!businessDate(date)) throw new CustomerApiError('VALIDATION_FAILED');
      reviewed = undefined;
      return send('settlement', { businessDate: date }, value => {
        history = value === undefined ? undefined : settlementHistory(value, date);
        return history ?? null;
      });
    },
    preview: (date: string) => {
      if (!businessDate(date)) throw new CustomerApiError('VALIDATION_FAILED');
      reviewed = undefined;
      return send('preview', { businessDate: date }, result => {
        reviewed = Object.freeze(previewSummary(result, date));
        return reviewed;
      });
    },
    pendingDate: () => {
      const item = ownPending();
      return item && 'summary' in item ? item.summary.businessDate : undefined;
    },
    close: (summary: ReconciliationPreview, key?: string) => {
      if (!access || access.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
      if (pending.has(access.accountId) || ownReference() || !reviewed || reviewed !== summary) throw invalid();
      const command = { key: assignedKey(key), summary, account: access.accountId };
      pending.set(command.account, command);
      reviewed = undefined;
      return submit('close', command);
    },
    recover: () => {
      const original = access && pending.get(access.accountId);
      if (!original || !('summary' in original)) throw invalid();
      return submit('receipt', original);
    },
    history: (view: HistoryView, query: HistoryQuery, previous?: Period, prefix?: HistoryCursor) => {
      const body = historyBody(view, query);
      reviewed = undefined;
      return send(view, body, result => historyPage(result, view, body, previous, prefix));
    },
    logout: () => {
      access = undefined;
      return ports.lock(async () => {
        await request('finance-auth/logout', 'POST', undefined, { 'X-CSRF-Token': await csrf() });
      });
    },
  };
}

export function cashierSession(station: string, ports: Ports = financePorts) {
  const prefix = 'finance-auth';
  const { request, csrf, session } = staffTransport(ports, 'FINANCE', prefix, () => { access = undefined; });
  let access: ReturnType<typeof session> | undefined;
  const path = 'finance-operations/sites/' + requireId(station) + '/remittances/';
  type Pending = { offer: Correction; key: string };
  const corrections = new Map<string, Pending>();
  let reviewed: Correction | undefined;
  function post(action: 'corrections/preview' | 'corrections/confirm' | 'corrections/receipt' | 'journal' | 'count/preview' | 'count/confirm' | 'count/receipt'
      | 'opening/current' | 'opening/confirm' | 'opening/receipt'
      | 'holder' | 'holder/receipt' | 'closing/review' | 'closing/confirm' | 'closing/receipt', body: unknown, key?: string,
      progress?: { sent: boolean; received: boolean }) {
    const current = access;
    return ports.lock(async () => {
      if (!current || current !== access || current.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
      const proof = await csrf();
      if (current !== access || current.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
      if (progress) progress.sent = true;
      const result = await request(path + action, 'POST', body, { Authorization: 'Bearer ' + current.token,
        'X-CSRF-Token': proof, ...(key ? { 'Idempotency-Key': requireId(key) } : {}) });
      if (progress) progress.received = true;
      if (access !== current || current.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
      return result;
    });
  }
  async function correct(actor: string, command: Pending, lookup: boolean) {
    const progress = { sent: false, received: false };
    try {
      const data = await post(lookup ? 'corrections/receipt' : 'corrections/confirm', command.offer, command.key, progress);
      if (corrections.get(actor) !== command) throw invalid();
      const receipt = correctionReceipt(command.offer, data);
      corrections.delete(actor);
      return receipt;
    } catch (error) {
      if (!lookup && !progress.received && corrections.get(actor) === command && (!progress.sent
          || error instanceof CustomerApiError && [400,401,403,409].includes(error.status))) corrections.delete(actor);
      throw error;
    }
  }
  function cashier() {
    if (!access || access.expires <= ports.now()) throw new CustomerApiError('SESSION_INVALID', 401);
    return access.accountId;
  }
  return {
    pendingCorrection: () => access && access.expires > ports.now() ? corrections.get(access.accountId)?.offer : undefined,
    previewCorrection: async (caseId: string) => {
      if (corrections.has(cashier())) throw invalid();
      reviewed = undefined;
      const item = await post('corrections/preview', { caseId: requireId(caseId), caseRevision: 1 });
      reviewed = correctionOffer(caseId, item);
      return reviewed;
    },
    confirmCorrection: (offer: Correction, key: string) => {
      const actor = cashier();
      if (!reviewed || reviewed !== offer || corrections.has(actor)) throw invalid();
      const command = { offer, key: requireId(key) };
      reviewed = undefined;
      corrections.set(actor, command);
      return correct(actor, command, false);
    },
    recoverCorrection: () => {
      const actor = cashier(), command = corrections.get(actor);
      if (!command) throw invalid();
      return correct(actor, command, true);
    },
    start: (credentials?: { email: string; password: string }) => ports.lock(async () => {
      access = undefined;
      reviewed = undefined;
      access = session(await request(prefix + (credentials ? '/login' : '/refresh'), 'POST', credentials,
        { 'X-CSRF-Token': await csrf() }));
      return { accountId: access.accountId, expires: access.expires };
    }),
    assigned: () => post('opening/current', {}),
    openShift: (key: string, body: unknown) => post('opening/confirm', body, key),
    openingReceipt: (key: string, body: unknown) => post('opening/receipt', body, key),
    stateHolder: (key: string, body: unknown) => post('holder', body, key),
    holderReceipt: (key: string, body: unknown) => post('holder/receipt', body, key),
    reviewClosing: (body: unknown) => post('closing/review', body),
    confirmClosing: (key: string, body: unknown) => post('closing/confirm', body, key),
    closingReceipt: (key: string, body: unknown) => post('closing/receipt', body, key),
    read: (body: unknown) => post('journal', body),
    preview: (body: unknown) => post('count/preview', body),
    confirm: (key: string, body: unknown) => post('count/confirm', body, key),
    receipt: (key: string, body: unknown) => post('count/receipt', body, key),
    logout: () => ports.lock(async () => {
      access = undefined;
      await request(prefix + '/logout', 'POST', undefined, { 'X-CSRF-Token': await csrf() });
    }),
  };
}
