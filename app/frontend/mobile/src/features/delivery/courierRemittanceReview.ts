import { deliveryUuid } from './courierDeliveryAssignments';
import { releaseVersion } from './courierDeliveryRelease';

// Normalized Finance facts for a specific selection, not an HTTP DTO. The shift
// Station comes from Finance, never from the last delivery or the COD journal.
type Scope = Readonly<{
  courierId: string;
  stationId: string;
  shiftId: string;
  shiftVersion: number;
}>;
type Due = Readonly<{ collectionId: string; assignmentVersion: number; dueVnd: number }>;
type Selection = Scope & Readonly<{ items: readonly Due[] }>;
type Declaration = Readonly<{ collectionId: string; declaredVnd: number }>;

function unavailable(): never { throw new Error('REMITTANCE_REVIEW_UNAVAILABLE'); }

function total(left: number, right: number) {
  const sum = left + right;
  if (!Number.isSafeInteger(sum)) unavailable();
  return sum;
}

/** Pure review only. Finance decides admissibility and performs any allocation. */
export function reviewCourierRemittance(scope: Scope, selected: Selection, entries: readonly Declaration[]) {
  const { courierId, stationId, shiftId, shiftVersion } = scope;
  if (!deliveryUuid(courierId) || !deliveryUuid(stationId) || !deliveryUuid(shiftId) || !releaseVersion(shiftVersion)
    || selected.courierId !== courierId || selected.stationId !== stationId
    || selected.shiftId !== shiftId || selected.shiftVersion !== shiftVersion
    || !Array.isArray(selected.items) || !Array.isArray(entries)
    || !selected.items.length || selected.items.length !== entries.length) unavailable();

  const declared = new Map<string, number>();
  for (const entry of entries) {
    if (!entry || !deliveryUuid(entry.collectionId) || declared.has(entry.collectionId)
      || !Number.isSafeInteger(entry.declaredVnd) || entry.declaredVnd < 0
      || Object.keys(entry).some(field => field !== 'collectionId' && field !== 'declaredVnd')) unavailable();
    declared.set(entry.collectionId, entry.declaredVnd);
  }

  let dueVnd = 0, declaredVnd = 0;
  const lines = Array.from(selected.items, (item: Due) => {
    if (!item || !deliveryUuid(item.collectionId) || !releaseVersion(item.assignmentVersion) || !Number.isSafeInteger(item.dueVnd)
      || item.dueVnd <= 0) unavailable();
    const amount = declared.get(item.collectionId);
    if (amount === undefined) unavailable();
    declared.delete(item.collectionId);
    dueVnd = total(dueVnd, item.dueVnd);
    declaredVnd = total(declaredVnd, amount);
    return Object.freeze({ collectionId: item.collectionId, assignmentVersion: item.assignmentVersion,
      dueVnd: item.dueVnd, declaredVnd: amount, differs: item.dueVnd !== amount });
  });
  return Object.freeze({ courierId, stationId, shiftId, shiftVersion, lines: Object.freeze(lines),
    dueVnd, declaredVnd, differs: lines.some(line => line.differs) });
}

/** Compare a fresh, independently authorized read before proceeding. Order is immaterial. */
export function recheckCourierRemittance(review: ReturnType<typeof reviewCourierRemittance>,
  current: Scope, fresh: Selection) {
  if (review.courierId !== current.courierId || review.stationId !== current.stationId
    || review.shiftId !== current.shiftId || review.shiftVersion !== current.shiftVersion) unavailable();
  const entries = review.lines.map(({ collectionId, declaredVnd }) => ({ collectionId, declaredVnd }));
  const checked = reviewCourierRemittance(current, fresh, entries);
  const previous = new Map(review.lines.map(line => [line.collectionId, line]));
  for (const line of checked.lines) {
    const prior = previous.get(line.collectionId);
    if (!prior || line.assignmentVersion !== prior.assignmentVersion || line.dueVnd !== prior.dueVnd) unavailable();
  }
  return checked;
}
