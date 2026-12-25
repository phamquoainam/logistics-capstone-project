import StationReturnHandover from '../../src/customer/StationReturnHandover';
import StationReturnApproval from '../../src/customer/StationReturnApproval';
import { operationsClient } from '../../src/customer/operations-client';
import type { StationReturnCommand } from '../../src/customer/return-handover';
import { createRoot } from 'react-dom/client';
import { ShipmentReturn } from '../../src/customer/ShipmentReturn';
import { customerClient, CustomerApiError, type ReturnCommand } from '../../src/customer/client';
import type { ReturnHandoverCommand, ReturnHandoverReceipt } from '../../src/customer/return-handover';
import { toolsItem, toolsContext } from './business-tools-fixture';
import '../../src/customer/workspace.css';
import '../../src/customer/shipment-entry.css';
import '../../src/customer/shipment-return.css';

// Isolated presentation fixture only: no installed API, authority or business evidence.
const scenario = new URLSearchParams(location.search).get('case');
const shipment = toolsItem().record.shipment;
shipment.facilityId = '10000000-0000-4000-8000-000000000123';
shipment.parcels = [shipment.parcels[0], { ...shipment.parcels[0], id: '10000000-0000-4000-8000-000000000124', parcelNumber: 2 }];
const snapshot = { status: 'authenticated' as const, subject: { accountId: shipment.creatorAccountId, displayName: 'Synthetic', verifiedEmail: 'test@example.invalid', securityVersion: 1 }, error: null };
customerClient.getSnapshot = () => snapshot;
customerClient.subscribe = () => () => {};
customerClient.returnsEnabled = scenario !== 'disabled';
let pending: ReturnCommand | undefined;
let writes = 0;
customerClient.returnLookup = () => pending && structuredClone(pending);
customerClient.returnAction = async (operation, input) => {
  if (scenario === 'unavailable') throw new CustomerApiError('RETURN_SOURCE_UNAVAILABLE', 503);
  if (operation === 'history') return scenario?.startsWith('physical') ? { shipmentId: shipment.id, parcelIds: shipment.parcels.map(p => p.id), requestId: '10000000-0000-4000-8000-000000000125', requestVersion: 1, receiptId: '10000000-0000-4000-8000-000000000126', recordedAt: '2026-12-24T17:00:00Z' } : undefined;
  if (operation === 'preview') return 'CAN_REQUEST';
  if (operation === 'request') {
    if (++writes !== 1) throw Error('DUPLICATE_UI_WRITE');
    pending = structuredClone(input);
    if (scenario === 'unknown') throw new CustomerApiError('OUTCOME_UNKNOWN');
  }
  if (!pending || pending.key !== input.key || pending.parcelIds.join() !== input.parcelIds.join()) throw Error('ORIGINAL_BINDING_REQUIRED');
  return { shipmentId: input.shipmentId, parcelIds: [...input.parcelIds], requestId: '10000000-0000-4000-8000-000000000125',
    requestVersion: 1, receiptId: '10000000-0000-4000-8000-000000000126', recordedAt: '2026-12-24T17:00:00Z' };
};
customerClient.physicalReturnsEnabled = !!scenario?.startsWith('physical');
let physicalPending: ReturnHandoverCommand | undefined, physicalWrites = 0, physicalReads = 0;
let physicalReceipt: ReturnHandoverReceipt | undefined;
customerClient.returnHandoverPending = () => physicalPending && structuredClone(physicalPending);
customerClient.returnHandoverCurrent = async owner => {
  if (scenario === 'physical-denied') throw new CustomerApiError('RETURN_SOURCE_UNAVAILABLE', 503);
  physicalReads++;
  return { returnId: owner.returnId, shipmentId: owner.shipmentId, parcelIds: [...owner.parcelIds], returnVersion: 2,
    stationId: '10000000-0000-4000-8000-000000000127', stationVersion: 1, sourceDigest: 'a'.repeat(64),
    confirmationId: physicalReceipt?.confirmationId ?? null,
    handoverReceiptId: physicalReads > 1 && physicalReceipt ? '10000000-0000-4000-8000-000000000129' : null,
    stage: physicalReads > 1 && physicalReceipt ? 'RETURNED' : physicalReceipt ? 'RECIPIENT_CONFIRMED' : 'AVAILABLE',
    canConfirmRecipient: !physicalReceipt, canCompleteHandover: false };
};
customerClient.returnHandoverConfirm = async command => {
  if (++physicalWrites !== 1) throw Error('DUPLICATE_PHYSICAL_UI_WRITE');
  physicalPending = structuredClone(command);
  physicalReceipt = { ...command.selected, confirmationId: '10000000-0000-4000-8000-000000000128',
    confirmedAt: '2026-12-25T05:00:00Z', handoverReceiptId: null, handedOverAt: null, stage: 'RECIPIENT_CONFIRMED' };
  if (scenario === 'physical-unknown') throw new CustomerApiError('OUTCOME_UNKNOWN');
  physicalPending = undefined; return physicalReceipt;
};
customerClient.returnHandoverReceipt = async command => {
  if (!physicalPending || physicalPending.key !== command.key) throw Error('ORIGINAL_PHYSICAL_COMMAND_REQUIRED');
  physicalPending = undefined; return physicalReceipt;
};
const context = { ...toolsContext, permissions: scenario === 'readonly' ? ['shipment.draft.read'] : [...toolsContext.permissions, 'shipment.actions.manage'] };
const stationId = '10000000-0000-4000-8000-000000000127';
let stationPending: StationReturnCommand | undefined, stationWrites = 0;
operationsClient.getSnapshot = () => ({ status: 'authenticated', error: null, subject: { accountId: shipment.creatorAccountId,
  environment: 'TEST', displayName: 'Synthetic Operations', principalType: 'STAFF', purpose: 'OPERATIONS' } });
operationsClient.listAssignmentSites = async () => [{ id: stationId, code: 'SIM-A1' }];
operationsClient.lookupStationParcel = async () => ({ policyVersion: 'BR13-BUSINESS-INTAKE-01', paymentState: 'UNPAID', simulation: true, scans: [],
  cargo: { shipmentId: shipment.id, shipmentCode: shipment.code, ownerType: 'BUSINESS', accountId: null,
    organizationId: shipment.organizationId, facilityId: shipment.facilityId, quoteId: shipment.quote.id,
    totalVnd: shipment.totalVnd, createdAt: shipment.createdAt, input: shipment.input, route: shipment.quote.route,
    parcels: shipment.parcels, handling: { shipmentId: shipment.id, state: 'AT_STATION', version: 1,
      parcels: shipment.parcels.map(p => ({ parcelId: p.id, parcelNumber: p.parcelNumber, barcode: 'AP-P-' + p.id.replaceAll('-', ''), state: 'AT_STATION' })),
      events: [], labelAvailable: true, simulation: true } } });
operationsClient.returnHandoverPending = () => stationPending && structuredClone(stationPending);
operationsClient.returnHandoverCurrent = async (_code, owner) => {
  if (scenario === 'station-denied') throw new CustomerApiError('RESOURCE_NOT_FOUND', 404);
  return { returnId: owner.returnId, returnVersion: 2, shipmentId: owner.shipmentId, stationId, stationVersion: 1,
    parcelIds: [...owner.parcelIds], sourceDigest: 'a'.repeat(64), confirmationId: scenario === 'station-waiting' ? null : '10000000-0000-4000-8000-000000000128',
    handoverReceiptId: null, stage: scenario === 'station-waiting' ? 'AVAILABLE' : 'RECIPIENT_CONFIRMED',
    canConfirmRecipient: false, canCompleteHandover: scenario !== 'station-waiting' };
};
function completed(command: StationReturnCommand): ReturnHandoverReceipt {
  return { ...command.selected, confirmationId: command.confirmationId, confirmedAt: '2026-12-25T05:00:00Z',
    handedOverAt: '2026-12-25T05:00:01Z', handoverReceiptId: '10000000-0000-4000-8000-000000000129', stage: 'RETURNED' };
}
operationsClient.returnHandoverComplete = async command => {
  if (++stationWrites !== 1) throw Error('DUPLICATE_STATION_RETURN_WRITE');
  stationPending = structuredClone(command);
  if (scenario === 'station-unknown') throw new CustomerApiError('OUTCOME_UNKNOWN');
  stationPending = undefined; return completed(command);
};
operationsClient.returnHandoverReceipt = async command => {
  if (!stationPending || stationPending.key !== command.key) throw Error('ORIGINAL_STATION_COMMAND_REQUIRED');
  stationPending = undefined; return completed(command);
};
let approvalPending: import('../../src/customer/return-handover').ReturnApprovalCommand | undefined, approvalWrites = 0;
const approvalResult = (returnId: string): import('../../src/customer/return-handover').ReturnApprovalView => ({
  returnId, returnVersion: 2, status: 'APPROVED', receiptId: '10000000-0000-4000-8000-000000000130', decidedAt: '2026-12-25T05:00:00Z' });
const approvalClient = {
  listAssignmentSites: operationsClient.listAssignmentSites,
  returnApprovalPending: () => approvalPending && structuredClone(approvalPending),
  returnApprovalCurrent: async (_code: string, returnId: string) => {
    if (scenario === 'approval-denied') throw new CustomerApiError('RESOURCE_NOT_FOUND', 404);
    return scenario === 'approval-reload' ? approvalResult(returnId)
      : { returnId, returnVersion: 1 as const, status: 'REQUESTED' as const, receiptId: null, decidedAt: null };
  },
  returnApprovalSubmit: async (_code: string, returnId: string) => {
    if (++approvalWrites !== 1) throw Error('DUPLICATE_APPROVAL_UI_WRITE');
    approvalPending = { accountId: '10000000-0000-4000-8000-000000000131', stationId: '10000000-0000-4000-8000-000000000127', returnId, key: '10000000-0000-4000-8000-000000000132' };
    if (scenario === 'approval-unknown') throw new CustomerApiError('OUTCOME_UNKNOWN');
    approvalPending = undefined; return approvalResult(returnId);
  },
  returnApprovalReceipt: async (command: import('../../src/customer/return-handover').ReturnApprovalCommand) => {
    if (!approvalPending || command.key !== approvalPending.key) throw Error('ORIGINAL_APPROVAL_REQUIRED');
    approvalPending = undefined; return approvalResult(command.returnId);
  },
};
createRoot(document.getElementById('probe')!).render(<div className="pw-shell"><section className="sd-page">{scenario?.startsWith('approval-') ? <StationReturnApproval client={approvalClient} /> : scenario?.startsWith('station-') ? <StationReturnHandover /> : <ShipmentReturn shipment={shipment} context={context} />}</section></div>);
