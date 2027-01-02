import { CustomerApiError } from './client';
import { assignmentUuid as uuid } from './delivery-assignments';
import { instantNanos, isLinehaulInstant as instant } from './linehaul-time';
import type { createStaffClient, PickupAssignmentSelection } from './staff-client';

type Session = Pick<ReturnType<typeof createStaffClient<'OPERATIONS'>>, 'operationsRequest' | 'pickupAssignmentRequest'>;
export type PickupStation = Readonly<{ id: string; code: string; name: string; version: number }>;
export type PoolCursor = Readonly<{ recordedAt: string; requestId: string }>;
export type OpenPickup = Readonly<{
  requestId: string; requestVersion: number; start: string; end: string; zone: string; parcelCount: number;
  locality: string; administrativeArea: string;
}>;
export type PoolQuery = Readonly<{ station: PickupStation; date?: string; requestId?: string; after?: PoolCursor; limit: number }>;
export type PickupPage = { items: OpenPickup[]; next: PoolCursor | null };
export type Recovery = Pick<OpenPickup, 'requestId' | 'requestVersion' | 'start' | 'end' | 'zone'> & { consentId: string };
export type CourierPage = { items: { id: string; displayName: string }[]; nextAfter: string | null; recommendedCourierId?: string };
type CandidateQuery = Pick<PoolQuery, 'station' | 'limit'> & Pick<OpenPickup, 'requestId' | 'requestVersion'>
  & { after?: string; previous?: Pick<PickupReceipt, 'assignmentId' | 'assignmentVersion'> & { courierId: string } };
export type AssignmentAttempt = Readonly<{ selection: PickupAssignmentSelection; parcelCount: number; end: string }>;
export type PickupReceipt = Readonly<{ assignmentId: string; assignmentVersion: number; parcelCount: number; assignedAt: string }>;
export type RevocationReceipt = Omit<PickupReceipt, 'assignedAt'> & { revokedAt: string };

const invalid = (): never => { throw new CustomerApiError('RESPONSE_INVALID'); };
const reject = (): never => { throw new CustomerApiError('VALIDATION_FAILED'); };
const positive = (v: unknown): v is number => Number.isSafeInteger(v) && Number(v) > 0;

// The operator may keep this reference. Neither browser storage nor the reference holds the reason.
export function pickupReference({ selection: s, parcelCount, end }: AssignmentAttempt) {
  const change = s.replacement;
  return [change ? change.revoke ? 'REVOKE' : 'REASSIGN' : 'ASSIGN', s.stationId, s.stationVersion,
    s.requestId, s.requestVersion, s.courierId, s.operationKey, parcelCount, end,
    ...(change ? [change.previousAssignmentId, change.previousAssignmentVersion] : [])].join('/');
}

export function pickupLookup(station: PickupStation, reference: string, reason: string): AssignmentAttempt | undefined {
  const parts = reference.split('/');
  const [kind, stationId, version, requestId, revision, courierId, operationKey, count, end, previousAssignmentId, prior] = parts;
  const stationVersion = Number(version), requestVersion = Number(revision), parcelCount = Number(count);
  if (station.id !== stationId || station.version !== stationVersion || !uuid(requestId) || !uuid(courierId)
    || !uuid(operationKey) || !positive(requestVersion) || !positive(parcelCount) || !instant(end)) return;
  const selection = { stationId, stationVersion, requestId, requestVersion, courierId, operationKey };
  let attempt: AssignmentAttempt = { selection, parcelCount, end };
  if (kind === 'REVOKE' || kind === 'REASSIGN') {
    const previousAssignmentVersion = Number(prior);
    if (!uuid(previousAssignmentId) || !positive(previousAssignmentVersion) || previousAssignmentVersion >= Number.MAX_SAFE_INTEGER
      || !reason || reason !== reason.trim() || [...reason].length > 250 || /[\p{Cc}\p{Cs}]/u.test(reason)) return;
    attempt = { ...attempt, selection: { ...selection, replacement: {
      previousAssignmentId, previousAssignmentVersion, reason, revoke: kind === 'REVOKE' ? true : undefined,
    } } };
  }
  if (pickupReference(attempt) === reference) return attempt;
}

function displayText(value: unknown): value is string {
  return typeof value === 'string' && !!value && value === value.trim() && [...value].length <= 160
    && !/\p{Cc}/u.test(value);
}
function fields(value: unknown, names: string[]) {
  if (!value || typeof value !== 'object' || Array.isArray(value) || Object.keys(value).length !== names.length
    || names.some(k => !Object.hasOwn(value, k))) return invalid();
  return value as Record<string, unknown>;
}
function position(value: unknown): PoolCursor {
  const { recordedAt, requestId } = fields(value, ['recordedAt', 'requestId']);
  if (!uuid(requestId) || !instant(recordedAt) || recordedAt.length > 27
    || !/:\d\d(?:\.\d{3}(?:\d{3})?)?Z$/.test(recordedAt) || instantNanos(recordedAt) < 0n) return invalid();
  return { recordedAt, requestId };
}

function localDate(start: string, zone: string) {
  try {
    const parts = new Intl.DateTimeFormat('en-CA', { timeZone: zone, year: 'numeric', month: '2-digit', day: '2-digit' })
      .formatToParts(new Date(start));
    return ['year','month','day'].map(name => parts.find(part => part.type === name)?.value).join('-');
  } catch { return invalid(); }
}

export function parsePickupPage(value: unknown, query: PoolQuery): PickupPage {
  const page = fields(value, ['stationId', 'stationVersion', 'items', 'next']);
  if (page.stationId !== query.station.id || page.stationVersion !== query.station.version
    || !Array.isArray(page.items) || page.items.length > query.limit
    || (query.requestId !== undefined && (page.next !== null || page.items.length > 1))) return invalid();
  const seen = new Set<string>();
  const items = page.items.map(item => {
    const { requestId, requestVersion, start, end, zone, parcelCount, locality, administrativeArea } =
      fields(item, ['requestId', 'requestVersion', 'start', 'end', 'zone', 'parcelCount', 'locality', 'administrativeArea']);
    if (!uuid(requestId) || seen.has(requestId) || !positive(requestVersion) || !positive(parcelCount)
      || !displayText(locality) || !displayText(administrativeArea)
      || !instant(start) || !instant(end) || instantNanos(start) >= instantNanos(end)
      || typeof zone !== 'string' || !zone || zone.length > 64) return invalid();
    const date = localDate(start, zone);
    if ((query.date && date !== query.date) || (query.requestId !== undefined && requestId !== query.requestId)) return invalid();
    seen.add(requestId);
    return { requestId, requestVersion, start, end, zone, parcelCount, locality, administrativeArea };
  });
  const next = page.next === null ? null : position(page.next);
  if (next && query.after) {
    const delta = instantNanos(next.recordedAt) - instantNanos(query.after.recordedAt);
    if (delta < 0n || (delta === 0n && next.requestId <= query.after.requestId)) return invalid();
  }
  if (next && items.length === query.limit && next.requestId !== items.at(-1)?.requestId) return invalid();
  return { items, next };
}

function parseCandidates(value: unknown, query: CandidateQuery, actor: string): CourierPage {
  const names = ['stationId', 'stationVersion', 'requestId', 'requestVersion', 'items', 'nextAfter'];
  if (value && typeof value === 'object' && Object.hasOwn(value, 'recommendedCourierId')) names.push('recommendedCourierId');
  const page = fields(value, names);
  if (page.stationId !== query.station.id || page.stationVersion !== query.station.version
    || page.requestId !== query.requestId || page.requestVersion !== query.requestVersion
    || !Array.isArray(page.items) || page.items.length > query.limit) return invalid();
  let previous = query.after;
  const items = page.items.map(row => {
    const { id, displayName } = fields(row, ['id', 'displayName']);
    if (!uuid(id) || id === actor || id === query.previous?.courierId || (previous && id <= previous) || !displayText(displayName)) return invalid();
    previous = id;
    return { id, displayName };
  });
  const { nextAfter } = page;
  if (nextAfter !== null && (!uuid(nextAfter) || items.length !== query.limit || nextAfter !== previous)) return invalid();
  if (Object.hasOwn(page, 'recommendedCourierId')) {
    const { recommendedCourierId } = page;
    if (query.after || nextAfter || !uuid(recommendedCourierId) || !items.some(item => item.id === recommendedCourierId)) return invalid();
    return { items, nextAfter, recommendedCourierId };
  }
  return { items, nextAfter };
}

export function parsePickupReceipt(value: unknown, attempt: AssignmentAttempt): PickupReceipt | RevocationReceipt {
  const { selection } = attempt;
  const prior = selection.replacement;
  const receipt = fields(value, ['stationId', 'stationVersion', 'requestId', 'requestVersion', 'operationKey',
    'courierId', 'assignmentId', 'assignmentVersion', 'parcelCount', prior?.revoke ? 'revokedAt' : 'assignedAt']);
  const { assignmentId, assignmentVersion, parcelCount, assignedAt, revokedAt } = receipt;
  if (!uuid(assignmentId) || !positive(assignmentVersion)
    || assignmentVersion !== (prior ? prior.previousAssignmentVersion + 1 : 1)
    || !positive(parcelCount) || parcelCount !== attempt.parcelCount
    || receipt.stationId !== selection.stationId || receipt.stationVersion !== selection.stationVersion
    || receipt.requestId !== selection.requestId || receipt.requestVersion !== selection.requestVersion
    || receipt.operationKey !== selection.operationKey || receipt.courierId !== selection.courierId) return invalid();
  if (prior?.revoke) {
    if (assignmentId !== prior.previousAssignmentId || !instant(revokedAt) || !instant(attempt.end)
      || instantNanos(revokedAt) >= instantNanos(attempt.end)) return invalid();
    return { assignmentId, assignmentVersion, parcelCount, revokedAt };
  }
  if (assignmentId === prior?.previousAssignmentId || !instant(assignedAt) || !instant(attempt.end)
    || instantNanos(assignedAt) >= instantNanos(attempt.end)) return invalid();
  return { assignmentId, assignmentVersion, parcelCount, assignedAt };
}

function recovery(value: unknown): Recovery {
  const { consentId, requestId, requestVersion, start, end, zone } =
    fields(value, ['consentId', 'requestId', 'requestVersion', 'start', 'end', 'zone']);
  if (!uuid(consentId) || !uuid(requestId) || !positive(requestVersion) || !instant(start) || !instant(end)
    || instantNanos(start) >= instantNanos(end) || !displayText(zone)) return invalid();
  localDate(start, zone);
  return { consentId, requestId, requestVersion, start, end, zone };
}

export function createPickupDispatch(session: Session, current: (code: string) => string | undefined) {
  function verify(station: PickupStation) {
    if (!uuid(station.id) || current(station.code) !== station.id || !positive(station.version)) reject();
  }
  return {
    recoveries(station: PickupStation) {
      verify(station);
      return session.operationsRequest('ops/sites/' + station.id + '/pickup-recoveries?stationVersion=' + station.version, value => {
        verify(station);
        if (!Array.isArray(value) || value.length > 25) return invalid();
        const rows = value.map(recovery);
        if (new Set(rows.map(item => item.requestId)).size !== rows.length) return invalid();
        return rows;
      });
    },
    confirmRecovery(station: PickupStation, selection: Recovery, key: string) {
      verify(station);
      const consent = recovery(selection);
      if (!uuid(key)) return reject();
      return session.operationsRequest('ops/sites/' + station.id + '/pickup-recoveries/' + consent.consentId, value => {
        verify(station);
        const saved = recovery(value);
        if (saved.consentId !== consent.consentId || saved.requestId !== consent.requestId
          || saved.requestVersion !== consent.requestVersion || saved.start !== consent.start
          || saved.end !== consent.end || saved.zone !== consent.zone) return invalid();
        return saved;
      }, 'POST', { stationVersion: station.version }, key);
    },
    list(query: PoolQuery) {
      const { station, limit, after, date, requestId } = query;
      verify(station);
      if (!positive(limit) || limit > 25) return reject();
      const search = new URLSearchParams({ stationVersion: String(station.version), limit: String(limit) });
      if (requestId !== undefined) {
        if (!uuid(requestId) || after !== undefined) return reject();
        search.set('requestId', requestId);
      }
      if (date !== undefined) {
        if (!/^\d{4}-\d\d-\d\d$/.test(date) || !instant(date + 'T00:00:00Z')) return reject();
        search.set('date', date);
      }
      if (after) {
        const cursor = position(after);
        search.set('afterRecordedAt', cursor.recordedAt);
        search.set('afterRequestId', cursor.requestId);
      }
      return session.operationsRequest('ops/sites/' + station.id + '/pickup-requests?' + search, value => {
        verify(station);
        return parsePickupPage(value, { station, limit, after, date, requestId });
      });
    },
    candidates(query: CandidateQuery, actor: string) {
      const { station, requestId, requestVersion, limit, after } = query;
      verify(station);
      if (!uuid(actor) || !uuid(requestId) || !positive(requestVersion) || !positive(limit) || limit > 25
        || (after !== undefined && !uuid(after))) return reject();
      const search = new URLSearchParams({ stationVersion: String(station.version), requestVersion: String(requestVersion), limit: String(limit) });
      if (query.previous) {
        const { assignmentId, assignmentVersion, courierId } = query.previous;
        if (!uuid(assignmentId) || !positive(assignmentVersion) || !uuid(courierId)) return reject();
        search.set('previousAssignmentId', assignmentId);
        search.set('previousAssignmentVersion', String(assignmentVersion));
      }
      if (after) search.set('after', after);
      return session.operationsRequest('ops/sites/' + station.id + '/pickup-requests/' + requestId + '/couriers?' + search, value => {
        verify(station);
        return parseCandidates(value, query, actor);
      });
    },
    assignment(station: PickupStation, input: AssignmentAttempt, method: 'POST' | 'GET') {
      verify(station);
      const attempt = { ...input, selection: { ...input.selection } };
      if (attempt.selection.stationId !== station.id || attempt.selection.stationVersion !== station.version
        || !positive(attempt.parcelCount) || !instant(attempt.end)) return reject();
      return session.pickupAssignmentRequest(attempt.selection, value => {
        verify(station);
        return parsePickupReceipt(value, attempt);
      }, method);
    },
  };
}
