import { useSyncExternalStore } from 'react';
import { CustomerApiError } from './client';
import { operationsClient } from './operations-client';
import { pickupReference } from './pickup-dispatch';
import type { AssignmentAttempt, PickupReceipt, PickupStation, RevocationReceipt } from './pickup-dispatch';

type Command = { actor: string; station: PickupStation; attempt: AssignmentAttempt; reference?: string };
type Result = { state: 'sending' | 'checking' | 'unknown' | 'absent' | 'looking-up' }
  | { state: 'rejected'; message: string }
  | { state: 'locked' | 'rechecking'; receipt: PickupReceipt }
  | { state: 'revoked'; receipt: RevocationReceipt }
  | { state: 'confirmed'; receipt: PickupReceipt };
type Progress = Command & Result;

// Keep one original operation in this tab during navigation. Never retain the directory or area.
let active: Progress | undefined;
const listeners = new Set<() => void>();
function update(next?: Progress) {
  active = next;
  listeners.forEach(notify => notify());
}
function subscribe(notify: () => void) {
  listeners.add(notify);
  return () => { listeners.delete(notify); };
}
function operator() {
  const session = operationsClient.getSnapshot();
  return session.status === 'authenticated' ? session.subject?.accountId : undefined;
}
operationsClient.subscribe(() => {
  if (active && operator() !== active.actor) update();
});

export function usePickupCommand() {
  return useSyncExternalStore(subscribe, () => active);
}

export function dismissPickupCommand(progress: Progress) {
  if (progress === active && (progress.state === 'confirmed' || progress.state === 'revoked' || progress.state === 'rejected')) update();
}

export function leavePickupDispatch() {
  if (!active) return;
  if (active.state === 'revoked' || active.state === 'looking-up') return update();
  if (active.state === 'confirmed' || active.state === 'rechecking') {
    // Replacement lookup needs the private reason, already discarded on confirmation.
    update(active.receipt.assignmentVersion === 1 ? { ...active, state: 'locked' } : undefined);
  } else if (active.state === 'sending' || active.state === 'checking' || active.state === 'absent') {
    // Detach late responses and require a new lookup before any retry.
    update({ ...active, state: 'unknown' });
  }
}

export async function restorePickupReceipt(sites: readonly PickupStation[]) {
  if (active?.state !== 'locked') return;
  const { actor, station, attempt, receipt } = active;
  if (operator() !== actor || !sites.some(s => s.id === station.id && s.code === station.code && s.version === station.version)) {
    update();
    return;
  }
  const check: Progress = { ...active, state: 'rechecking' };
  update(check);
  let message = 'Không thể xác minh lại biên nhận. Hãy kiểm tra lịch sử phân công trước khi tiếp tục.';
  try {
    // SITE_READ alone does not authorize the receipt. A confirmed write can never become retryable.
    const fresh = await operationsClient.pickupDispatch.assignment(station, attempt, 'GET');
    if (active !== check) return;
    if ('assignedAt' in fresh && fresh.assignmentId === receipt.assignmentId && fresh.assignedAt === receipt.assignedAt
      && fresh.assignmentVersion === receipt.assignmentVersion && fresh.parcelCount === receipt.parcelCount) {
      update({ actor, station, attempt, state: 'confirmed', receipt: fresh });
      return;
    }
  } catch (error) {
    if (error instanceof CustomerApiError && (error.status === 401 || error.status === 403)) {
      message = 'Không đủ quyền xác minh phân công tại trạm này.';
    }
  }
  if (active === check) update({ actor, station, attempt, state: 'rejected', message });
}

// A pasted reference can only read a receipt. Even an authoritative 404 must never enable a retry.
export function lookupPickup(station: PickupStation, attempt: AssignmentAttempt) {
  const actor = operator();
  if (!actor || active || !operationsClient.canAct(station.code, 'PICKUP_ASSIGNMENT_WRITE')) return;
  return execute({ actor, station, attempt }, 'GET', true);
}

export async function sendPickup(command: Command, method: 'POST' | 'GET', previous?: Progress) {
  if (operator() !== command.actor) return;
  if (previous) {
    const selection = command.attempt.selection;
    if (previous !== active || previous.state !== 'confirmed' || method !== 'POST'
      || previous.actor !== command.actor || previous.station !== command.station
      || previous.attempt.selection.requestId !== selection.requestId
      || previous.attempt.selection.requestVersion !== selection.requestVersion
      || (previous.attempt.selection.courierId === selection.courierId) !== !!selection.replacement?.revoke
      || previous.receipt.assignmentId !== selection.replacement?.previousAssignmentId
      || previous.receipt.assignmentVersion !== selection.replacement.previousAssignmentVersion) return;
  } else if (active) {
    if (command !== active || (method === 'POST' ? active.state !== 'absent'
      : active.state !== 'unknown' && active.state !== 'absent')) return;
  } else if (method !== 'POST' || command.attempt.selection.replacement) return;
  return execute(command, method, false);
}

async function execute(command: Command, method: 'POST' | 'GET', lookupOnly: boolean) {
  const { actor, station, attempt } = command;
  const original = { actor, station, attempt, reference: pickupReference(attempt) };
  // Only an unresolved operation needs the original reason to recover or retry.
  const settled = { ...original, attempt: { ...attempt, selection: { ...attempt.selection, replacement: undefined } } };
  const busy: Progress = { ...original, state: lookupOnly ? 'looking-up' : method === 'POST' ? 'sending' : 'checking' };
  update(busy);
  try {
    const receipt = await operationsClient.pickupDispatch.assignment(station, attempt, method);
    if (active === busy) update('revokedAt' in receipt ? { ...settled, state: 'revoked', receipt } : { ...settled, state: 'confirmed', receipt });
  } catch (error) {
    if (active !== busy) return;
    const status = error instanceof CustomerApiError ? error.status : undefined;
    if (status === 401 || status === 403) {
      update({ ...settled, state: 'rejected', message: 'Không đủ quyền xác minh phân công tại trạm này.' });
    } else if (lookupOnly) {
      update({ ...settled, state: 'rejected', message: 'Chưa xác minh được biên nhận. Kiểm tra trạm, mã tra cứu và lý do gốc rồi tra lại.' });
    } else if (method === 'GET' && status === 404 && error instanceof CustomerApiError && error.code === 'RESOURCE_NOT_FOUND') {
      update({ ...original, state: 'absent' });
    } else if (status === 400 || status === 409 || status === 412 || status === 428) {
      update({ ...settled, state: 'rejected', message: attempt.selection.replacement?.revoke
        ? 'Không thể thu hồi. Kiểm tra lại phiên bản phân công và tình trạng lấy hàng.'
        : 'Không thể xác nhận phân công. Kiểm tra lại yêu cầu và lịch của nhân viên.' });
    } else {
      update({ ...original, state: 'unknown' });
    }
  }
}
