import { courierOrigin } from '../../platform/api/courierOrigin';
import { deliveryUuid } from './courierDeliveryAssignments';
import { recheckCourierRemittance, type reviewCourierRemittance } from './courierRemittanceReview';
import { remittanceWindow, type RemittanceShift } from './courierRemittanceSelection';

type Review = ReturnType<typeof reviewCourierRemittance>;
type Scope = Parameters<typeof recheckCourierRemittance>[1];
type Selection = Parameters<typeof recheckCourierRemittance>[2];
type Reader = Readonly<Pick<Scope, 'courierId' | 'stationId'> & { origin: string }>;

/**
 * In-memory arguments for Finance's recover(originalKey, reviewed, submitted).
 * Neither a network operation nor a journal. The caller provides the trusted API
 * origin and current session guard, and discards the closure on scope change.
 * Finance independently enforces COURIER_HISTORY at the time of lookup.
 */
export function bindRemittanceOriginal(
  origin: string, originalKey: string, review: Review, current: Scope & RemittanceShift, fresh: Selection,
  sessionCurrent: () => boolean,
) {
  if (!sessionCurrent() || !deliveryUuid(originalKey) || courierOrigin(origin) !== origin) unavailable();
  const checked = recheckCourierRemittance(review, current, fresh);
  const window = remittanceWindow(current);
  if (!window) unavailable();
  const { courierId, stationId, shiftId, shiftVersion, shiftAssignmentId, shiftAssignmentVersion, lines } = checked;
  const items = Object.freeze(lines.map(({ collectionId, assignmentVersion, dueVnd }) =>
    Object.freeze({ collectionId, assignmentVersion, dueVnd })));
  const reviewed = Object.freeze({ courierId, stationId, shiftId, shiftVersion, shiftAssignmentId,
    shiftAssignmentVersion, items });
  const submitted = Object.freeze(lines.map(({ collectionId, declaredVnd }) =>
    Object.freeze({ collectionId, declaredVnd })));
  const original = Object.freeze({ originalKey, reviewed, submitted });

  // Closing a shift changes its current revision. Receipt inspection always uses
  // the request's original shift and desk assignment, never a newly opened shift.
  let expired = false;
  const resolve = (reader: Reader, lookupKey: string) => {
    if (expired || !sessionCurrent()) {
      expired = true;
      unavailable();
    }
    if (reader.origin !== origin || reader.courierId !== courierId
      || reader.stationId !== stationId || lookupKey !== originalKey) unavailable();
    return original;
  };
  // Keep the selected interval local to the reader, outside the Finance command.
  return Object.freeze(Object.assign(resolve, { window }));
}

function unavailable(): never { throw new Error('REMITTANCE_ORIGINAL_UNAVAILABLE'); }
