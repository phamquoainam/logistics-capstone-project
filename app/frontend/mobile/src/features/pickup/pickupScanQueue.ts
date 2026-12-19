import * as Crypto from 'expo-crypto';
import { CourierApiError, type CourierNativeApiClient } from '../../platform/api/courierNativeApi';
import type { PickupOwner } from '../../platform/secure-storage/courierPickupStorage';
import { deliveryUuid } from '../delivery/courierDeliveryAssignments';
import { completionInstant } from '../delivery/courierDeliveryCompletion';
import { parsePickupDetail, parsePickupReceipt, pickupCommand, pickupLookup, validPickupSelection,
  type PickupCommand, type PickupDetail, type PickupLookup, type PickupSelection } from './courierPickup';

type Scan = Extract<PickupLookup, { kind: 'SCAN' }>;
type Payload = { task: PickupSelection; command: Extract<PickupCommand, { kind: 'SCAN' }> };
type Conflict = 'CHANGED' | 'DENIED' | 'EXPIRED' | 'SCANNED' | 'KEY';
type Outcome = { state: 'PENDING_SYNC' }
  | { state: 'CONFLICT'; reason: Conflict }
  | { state: 'ACK'; scanId: string; recordedAt: string };
export type ScanEntry = {
  lookup: Scan; stationId: string; created: number; attempts: number; lastAttempt: number | null;
  outcome: Outcome; payload: Payload | null;
};
type Entry = ScanEntry;
export type ScanStatus = Omit<Entry, 'payload'>;
export interface ScanJournal {
  // Atomic read/modify/write. No network or credentials inside this transaction.
  change<T>(owner: PickupOwner, work: (rows: Entry[]) => T): Promise<T>;
}

const day = 86_400_000;
function invalid(): never { throw new Error('PICKUP_QUEUE_INVALID'); }
function fields(value: object, names: string[]) {
  if (!value || Array.isArray(value) || Object.keys(value).length !== names.length
    || names.some(name => !Object.hasOwn(value, name))) invalid();
}

function validate(row: Entry) {
  fields(row, ['lookup', 'stationId', 'created', 'attempts', 'lastAttempt', 'outcome', 'payload']);
  const { lookup, stationId, created, attempts, lastAttempt, outcome, payload } = row;
  if (pickupLookup(lookup).kind !== 'SCAN' || !deliveryUuid(stationId)
    || !Number.isSafeInteger(created) || created <= 0 || !Number.isSafeInteger(attempts) || attempts < 0
    || (attempts === 0 ? lastAttempt !== null : !Number.isSafeInteger(lastAttempt) || !lastAttempt || lastAttempt < created)) invalid();
  switch (outcome.state) {
    case 'PENDING_SYNC':
      fields(outcome, ['state']);
      if (!payload) invalid();
      break;
    case 'CONFLICT':
      fields(outcome, ['state', 'reason']);
      if (!['CHANGED', 'DENIED', 'EXPIRED', 'SCANNED', 'KEY'].includes(outcome.reason)) invalid();
      break;
    case 'ACK':
      fields(outcome, ['state', 'scanId', 'recordedAt']);
      if (!attempts || payload !== null || !deliveryUuid(outcome.scanId) || !completionInstant(outcome.recordedAt)) invalid();
      break;
    default: invalid();
  }
  if (payload !== null) {
    fields(payload, ['task', 'command']);
    const { task, command } = payload;
    if (!validPickupSelection(task) || task.stationId !== stationId || task.assignmentId !== lookup.assignmentId
      || task.assignmentVersion !== lookup.assignmentVersion || pickupCommand(lookup, command).kind !== 'SCAN') invalid();
  }
}

function refresh(rows: Entry[], now: number) {
  if (!Array.isArray(rows)) invalid();
  const keys = new Set<string>();
  for (const row of rows) {
    validate(row);
    if (keys.has(row.lookup.operationKey)) invalid();
    keys.add(row.lookup.operationKey);
    if (row.payload && (now < (row.lastAttempt ?? row.created) || now - row.created >= day)) {
      row.payload = null;
      if (row.outcome.state === 'PENDING_SYNC') row.outcome = { state: 'CONFLICT', reason: 'EXPIRED' };
    }
  }
}

function status({ lookup, stationId, created, attempts, lastAttempt, outcome }: Entry): ScanStatus {
  return { lookup: { ...lookup }, stationId, created, attempts, lastAttempt, outcome: { ...outcome } };
}

export function scanRetryAt({ created, attempts, lastAttempt }: ScanStatus) {
  return lastAttempt === null ? created
    : lastAttempt + Math.min(60_000, 1000 * 2 ** Math.min(attempts - 1, 6));
}

function sameAttempt(row: Entry | undefined, ticket: ScanStatus) {
  return row && row.outcome.state !== 'ACK' && row.stationId === ticket.stationId
    && row.attempts === ticket.attempts && row.lastAttempt === ticket.lastAttempt
    && row.created === ticket.created && JSON.stringify(row.lookup) === JSON.stringify(ticket.lookup);
}

type Api = Pick<CourierNativeApiClient, 'getCourierPickupDetail' | 'commandCourierPickup' | 'recoverCourierPickup'>;

/** Explicit sync only. A crash after POST always restarts with the original key lookup. */
export class PickupScanQueue {
  constructor(private readonly journal: ScanJournal) {}

  list(owner: PickupOwner) {
    return this.journal.change(owner, rows => {
      refresh(rows, Date.now());
      return rows.map(status);
    });
  }

  enqueue(owner: PickupOwner, task: PickupSelection, detail: PickupDetail, input: PickupCommand, check: () => void) {
    const current = parsePickupDetail(detail, task);
    if (input.kind !== 'SCAN' || input.body.shipmentId !== current.shipmentId
      || !current.parcels.some(p => p.parcelId === input.body.parcelId && p.scanId === null)) invalid();
    const lookup: Scan = { kind: 'SCAN', operationKey: Crypto.randomUUID().toLowerCase(),
      assignmentId: task.assignmentId, assignmentVersion: task.assignmentVersion, parcelId: input.body.parcelId };
    const command = pickupCommand(lookup, input);
    if (command.kind !== 'SCAN') invalid();
    const row: Entry = { lookup, stationId: task.stationId, created: Date.now(), attempts: 0, lastAttempt: null,
      outcome: { state: 'PENDING_SYNC' }, payload: { task: { ...task, slot: { ...task.slot } }, command } };
    validate(row);
    return this.journal.change(owner, rows => {
      check();
      refresh(rows, Date.now());
      if (rows.some(existing => existing.lookup.operationKey === lookup.operationKey
        || (existing.lookup.assignmentId === lookup.assignmentId && existing.lookup.parcelId === lookup.parcelId)))
        return null;
      rows.push(row);
      return status(row);
    }).then(saved => {
      // Reject the duplicate only after committing any expired label redactions.
      if (!saved) throw new Error('PICKUP_ALREADY_QUEUED');
      return saved;
    });
  }

  /** One user action. Only the session manager's single 401 refresh may continue this attempt.
   * Reopen the journal and start from receipt lookup even if the rejected call was a POST. */
  beginSync(owner: PickupOwner, station: string, key: string, api: Api) {
    let continuation: ScanStatus | undefined;
    let started = false;
    return async (token: string, check: () => void) => {
      const previous = continuation;
      if (started && !previous) throw new Error('PICKUP_SYNC_SUPERSEDED');
      started = true;
      continuation = undefined;
      return this.reconcile(owner, station, key, api, token, check, previous, ticket => {
        if (!previous) continuation = ticket;
      });
    };
  }

  private async reconcile(owner: PickupOwner, station: string, key: string, api: Api, token: string,
    check: () => void, previous: ScanStatus | undefined, onUnauthorized: (ticket: ScanStatus) => void) {
    const { recoverCourierPickup: lookup, getCourierPickupDetail: detail, commandCourierPickup: write } = api;
    if (!lookup || !detail || !write) throw new Error('PICKUP_UNAVAILABLE');
    const changeAttempt = async <T extends object | null>(expected: ScanStatus | undefined,
      work: (row: Entry, now: number) => T): Promise<T> => {
      const result = await this.journal.change(owner, rows => {
        check();
        const now = Date.now();
        refresh(rows, now);
        const row = rows.find(r => r.lookup.operationKey === key && r.stationId === station);
        if (!rows.length) invalid(); // Roll back initialization of an unknown partition.
        if (expected && !sameAttempt(row, expected)) return 'PICKUP_SYNC_SUPERSEDED';
        if (!row || row.outcome.state === 'ACK') return 'PICKUP_QUEUE_INVALID';
        return work(row, now);
      });
      // Reject stale actions after expiry commits. Storage and scope failures still roll back.
      if (typeof result === 'string') throw new Error(result);
      return result;
    };
    const ticket = await changeAttempt(previous, (row, now) => {
      if (previous) return { ...row };
      if (now < scanRetryAt(row))
        return null; // Commit any expiry redaction even when retry must wait.
      row.attempts++;
      row.lastAttempt = now;
      return { ...row };
    });
    if (!ticket) throw new Error('PICKUP_RETRY_LATER');
    const finish = (outcome: Outcome) => changeAttempt(ticket, row => {
      if (outcome.state === 'ACK') row.payload = null;
      if (row.outcome.state === 'PENDING_SYNC' || outcome.state === 'ACK') row.outcome = outcome;
      return status(row);
    });
    const conflict = (reason: Conflict) => finish({ state: 'CONFLICT', reason });
    const ack = (value: unknown) => {
      const receipt = parsePickupReceipt(value, ticket.lookup, ticket.payload?.task.slot);
      if (receipt.kind !== 'SCAN') invalid();
      return finish({ state: 'ACK', scanId: receipt.scanId, recordedAt: receipt.recordedAt });
    };
    check();
    try {
      try { return await ack(await lookup(token, ticket.lookup)); }
      catch (error) {
        if (!(error instanceof CourierApiError && error.fromHttpResponse && error.status === 404
          && error.code === 'RESOURCE_NOT_FOUND' && deliveryUuid(error.requestId))) throw error;
      }
      check();
      // A conflict can be reconciled by receipt, never replayed over a newer state.
      if (ticket.outcome.state === 'CONFLICT') return finish(ticket.outcome);
      if (!ticket.payload) invalid();
      const { task, command } = ticket.payload;
      const current = parsePickupDetail(await detail(token, task), task);
      check();
      if (current.shipmentId !== command.body.shipmentId) return conflict('CHANGED');
      const parcel = current.parcels.find(item => item.parcelId === ticket.lookup.parcelId);
      if (!parcel) return conflict('CHANGED');
      if (parcel.scanId !== null) return conflict('SCANNED');
      // A second screen can reconcile or lose authority while this detail is in flight.
      // Re-read the durable attempt before sending. Keep HTTP outside the SQLite transaction.
      const latest = await changeAttempt(ticket, row => {
        if (row.outcome.state !== 'PENDING_SYNC') return status(row);
        if (JSON.stringify(row.payload) !== JSON.stringify(ticket.payload)) invalid();
        return null;
      });
      check();
      if (latest) return latest;
      const now = Date.now();
      if (now < (ticket.lastAttempt ?? ticket.created) || now - ticket.created >= day) return conflict('EXPIRED');
      return await ack(await write(token, ticket.lookup, command));
    } catch (error) {
      check();
      if (error instanceof CourierApiError && error.fromHttpResponse) {
        if (error.status === 401) onUnauthorized(status(ticket));
        if (error.status === 403) { await conflict('DENIED'); throw error; }
        if (error.status === 409 && error.code === 'IDEMPOTENCY_CONFLICT') return conflict('KEY');
        if ((error.status === 409 && error.code === 'STATE_CONFLICT')
          || (error.status === 412 && error.code === 'PRECONDITION_STALE')
          || (error.status === 404 && error.code === 'RESOURCE_NOT_FOUND' && deliveryUuid(error.requestId)))
          return conflict('CHANGED');
      }
      throw error;
    }
  }
}
