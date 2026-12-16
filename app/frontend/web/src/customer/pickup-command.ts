import { useSyncExternalStore } from 'react';
import { CustomerApiError } from './client';
import { operationsClient } from './operations-client';
import type { AssignmentAttempt, PickupReceipt, PickupStation } from './pickup-dispatch';

type Command = { actor: string; station: PickupStation; attempt: AssignmentAttempt };
type Result = { state: 'sending' | 'checking' | 'unknown' | 'absent' }
  | { state: 'rejected'; message: string }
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
  if (progress === active && (progress.state === 'confirmed' || progress.state === 'rejected')) update();
}

export async function sendPickup(command: Command, method: 'POST' | 'GET', previous?: Progress) {
  if (operator() !== command.actor) return;
  if (previous) {
    const selection = command.attempt.selection;
    if (previous !== active || previous.state !== 'confirmed' || method !== 'POST'
      || previous.actor !== command.actor || previous.station !== command.station
      || previous.attempt.selection.requestId !== selection.requestId
      || previous.attempt.selection.requestVersion !== selection.requestVersion
      || previous.attempt.selection.courierId === selection.courierId
      || previous.receipt.assignmentId !== selection.replacement?.previousAssignmentId
      || previous.receipt.assignmentVersion !== selection.replacement.previousAssignmentVersion) return;
  } else if (active) {
    if (command !== active || (method === 'POST' ? active.state !== 'absent'
      : active.state !== 'unknown' && active.state !== 'absent')) return;
  } else if (method !== 'POST' || command.attempt.selection.replacement) return;
  const { actor, station, attempt } = command;
  const original = { actor, station, attempt };
  // Only an unresolved operation needs the original reason to recover or retry.
  const settled = { actor, station, attempt: { ...attempt, selection: { ...attempt.selection, replacement: undefined } } };
  const busy: Progress = { ...original, state: method === 'POST' ? 'sending' : 'checking' };
  update(busy);
  try {
    const receipt = await operationsClient.pickupDispatch.assignment(station, attempt, method);
    if (active === busy) update({ ...settled, state: 'confirmed', receipt });
  } catch (error) {
    if (active !== busy) return;
    const status = error instanceof CustomerApiError ? error.status : undefined;
    if (status === 401 || status === 403) {
      update({ ...settled, state: 'rejected', message: 'Không đủ quyền xác minh phân công tại trạm này.' });
    } else if (method === 'GET' && status === 404 && error instanceof CustomerApiError && error.code === 'RESOURCE_NOT_FOUND') {
      update({ ...original, state: 'absent' });
    } else if (status === 400 || status === 409 || status === 412 || status === 428) {
      update({ ...settled, state: 'rejected', message: 'Không thể xác nhận phân công. Kiểm tra lại yêu cầu và lịch của nhân viên.' });
    } else {
      update({ ...original, state: 'unknown' });
    }
  }
}
