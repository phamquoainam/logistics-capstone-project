import { deliveryUuid } from './courierDeliveryAssignments';
import { completionInstant, validCompletionReference, type CourierCompletionReference } from './courierDeliveryCompletion';
import { observationProblem, type FailureObservation } from './courierFailureObservation';

export type FailureCommand = Readonly<{
  origin: string;
  courierId: string;
  siteId: string;
  selected: Readonly<CourierCompletionReference>;
  key: string;
  observation: Readonly<FailureObservation>;
  confirmed: true;
  cod?: true;
  codParcelIds?: readonly string[];
}>;

export type FailureResult = Readonly<{ attemptId: string; recordedAt: string }>;

export function failureEnvelope(command: FailureCommand) {
  const { selected, siteId, key, observation, confirmed, courierId } = command;
  if (!validCompletionReference(selected) || !deliveryUuid(key) || !deliveryUuid(courierId)
    || !deliveryUuid(siteId) || confirmed !== true || observationProblem(observation)
    || [observation.reason, observation.outcome, observation.site].some(v => typeof v !== 'string'))
    throw new Error('INVALID_FAILURE_OBSERVATION');
  const { assignmentId, assignmentVersion, parcelId, shipmentId } = selected;
  return {
    path: `/api/v1/courier/delivery-assignments/${assignmentId}/parcels/${parcelId}/failures`,
    headers: { 'Idempotency-Key': key, 'If-Match': `"${assignmentVersion}"` },
    body: JSON.stringify({ siteId, shipmentId, completionVersion: 1, reason: observation.reason,
      contactOutcome: observation.outcome, siteVerification: observation.site, confirmed,
      note: observation.note, proposedAt: observation.proposedAt }),
  };
}

export function failureResult(value: unknown, original: FailureCommand): FailureResult {
  if (value && typeof value === 'object' && !Array.isArray(value) && Object.keys(value).length === 2
    && Object.hasOwn(value, 'attemptId') && Object.hasOwn(value, 'recordedAt')) {
    const { attemptId, recordedAt } = value as Record<string, unknown>;
    const { assignmentId, parcelId, shipmentId } = original.selected;
    if (deliveryUuid(attemptId) && completionInstant(recordedAt)
      && ![assignmentId, parcelId, shipmentId, original.siteId, original.courierId, original.key].includes(attemptId))
      return Object.freeze({ attemptId, recordedAt });
  }
  throw new Error('INVALID_FAILURE_RECEIPT');
}
