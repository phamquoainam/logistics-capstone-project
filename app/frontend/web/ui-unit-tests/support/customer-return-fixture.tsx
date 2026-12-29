import { stationReturnsEnabled } from '../../src/customer/return-handover';
import { BrowserRouter } from 'react-router-dom';
import StationReturnPlanning from '../../src/customer/StationReturnPlanning';
import type { ReturnPlanView, ReturnPlanCommand, ReturnPlanReceipt } from '../../src/customer/return-planning';
import StationReturnHandover from '../../src/customer/StationReturnHandover';
import StationReturnApproval from '../../src/customer/StationReturnApproval';
import { operationsClient } from '../../src/customer/operations-client';
import type { StationReturnCommand } from '../../src/customer/return-handover';
import { createRoot } from 'react-dom/client';
import { ShipmentReturn } from '../../src/customer/ShipmentReturn';
import { customerClient, CustomerApiError, type ReturnCommand } from '../../src/customer/client';
import type { ReturnHandoverCommand, ReturnHandoverReceipt } from '../../src/customer/return-handover';
import { toolsItem, toolsContext } from './business-tools-fixture';
import { managementFixture } from './management-fixture';
import '../../src/customer/workspace.css';
import '../../src/customer/shipment-entry.css';
import '../../src/customer/shipment-return.css';
import '../../src/internal/internal.css';
import '../../src/internal/console.css';
import '../../src/customer/customer.css';
import '../../src/customer/staff.css';
import '../../src/customer/operations.css';
import '../../src/argo.css';
import '../../src/customer/ops-goal.css';

// Isolated presentation fixture only: no installed API, authority or business evidence.
const scenario = new URLSearchParams(location.search).get('case');
const personal = scenario?.startsWith('physical-personal') ? managementFixture(undefined, 1).items[0].record.shipment : undefined;
const shipment = toolsItem().record.shipment;
shipment.facilityId = '10000000-0000-4000-8000-000000000123';
shipment.parcels = [shipment.parcels[0], { ...shipment.parcels[0], id: '10000000-0000-4000-8000-000000000124', parcelNumber: 2 }];
const snapshot = { status: 'authenticated' as const, subject: { accountId: shipment.creatorAccountId, displayName: 'Synthetic', verifiedEmail: 'test@example.invalid', securityVersion: 1 }, error: null };
if (personal) {
  personal.parcels.push({ ...personal.parcels[0], id: shipment.parcels[1].id, parcelNumber: 2 });
  snapshot.subject.accountId = scenario === 'physical-personal-foreign' ? crypto.randomUUID() : personal.accountId;
}
customerClient.getSnapshot = () => snapshot;
customerClient.subscribe = () => () => {};
customerClient.returnsEnabled = scenario !== 'disabled';
let pending: ReturnCommand | undefined;
let writes = 0;
customerClient.returnLookup = () => pending && structuredClone(pending);
customerClient.returnAction = async (operation, input) => {
  if (scenario === 'unavailable') throw new CustomerApiError('RETURN_SOURCE_UNAVAILABLE', 503);
  const source = personal ?? shipment;
  if (personal && (input.business || input.accountId !== personal.accountId || input.shipmentId !== personal.id)) throw Error('WRONG_PERSONAL_SCOPE');
  if (operation === 'history') return scenario?.startsWith('physical') ? { shipmentId: source.id, parcelIds: source.parcels.map(p => p.id), requestId: '10000000-0000-4000-8000-000000000125', requestVersion: 1, receiptId: '10000000-0000-4000-8000-000000000126', recordedAt: '2026-12-24T17:00:00Z' } : undefined;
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
function returnStation(code: string, permissions: string[] = []): import('../../src/customer/operations-access').OperationsSite {
  return { id: stationId, code, name: code, type: 'STATION', version: 1, until: Date.now() + 300_000,
    capabilities: ['SITE_READ', 'LINEHAUL_RECEIVING'], permissions: ['SITE_READ', ...permissions] };
}
operationsClient.listReturnHandoverSites = async () => [returnStation('SIM-A1', ['RETURN_HANDOVER_CONFIRM'])];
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
  listReturnSites: async () => [returnStation('SIM-A1')],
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
const planId = (n: number) => '20000000-0000-4000-8000-' + String(n).padStart(12, '0');
let planPending: ReturnPlanCommand | undefined;
const planView: ReturnPlanView = { returnId: planId(1), returnVersion: 2, shipmentId: planId(2), stationCode: 'SIM-A2',
  route: { reference: { destinationSiteId: planId(3), linkId: planId(4), linkVersion: 1, originSiteVersion: 1, destinationSiteVersion: 1 }, destinationCode: 'SIM-A1', serviceCode: 'STANDARD' },
  parcels: [5,6].map(n => ({ parcelId: planId(n), handlingVersion: 1, expectedVersion: 1, decisionId: null, decisionVersion: null, allocated: false, canWrite: true })),
  manifests: [], nextAfter: null, canCreateManifest: true, manifest: null, trip: null, drivers: [] };
function planApply(command: ReturnPlanCommand): ReturnPlanReceipt {
  let targetId: string;
  switch (command.command.operation) {
    case 'SORT': {
      const row = planView.parcels.find(p => p.parcelId === command.command.input.parcelId)!;
      if (row.decisionId) throw Error('DUPLICATE_SORT');
      row.decisionId = planId(Number(row.parcelId.slice(-2)) + 10); row.expectedVersion++; row.decisionVersion = row.expectedVersion; targetId = row.decisionId; break;
    }
    case 'MANIFEST_CREATE': {
      if (planView.manifest) throw Error('DUPLICATE_MANIFEST');
      targetId = planId(20); planView.manifest = { id: targetId, code: 'AP-M-' + 'a'.repeat(32), version: 1, state: 'DRAFT',
        items: command.command.input.items, sealId: null, canSeal: true };
      planView.parcels.forEach(p => { p.allocated = true; }); break;
    }
    case 'MANIFEST_SEAL': {
      if (!planView.manifest || planView.manifest.state === 'SEALED') throw Error('DUPLICATE_SEAL');
      planView.manifest.state = 'SEALED'; planView.manifest.version = 2; planView.manifest.sealId = planId(21); planView.manifest.canSeal = false;
      planView.drivers = [{ id: planId(22), displayName: 'Tài xế kiểm thử' }]; targetId = planView.manifest.id; break;
    }
    case 'TRIP_CREATE': {
      if (planView.trip) throw Error('DUPLICATE_TRIP');
      targetId = planId(23); planView.trip = { id: targetId, code: 'AP-T-' + 'b'.repeat(32), version: 1, state: 'ASSIGNED' }; break;
    }
  }
  return { returnId: command.returnId, returnVersion: 2, shipmentId: command.shipmentId, operation: command.command.operation,
    targetId, targetVersion: command.version + 1, state: ({ SORT: 'SORTED', MANIFEST_CREATE: 'DRAFT', MANIFEST_SEAL: 'SEALED', TRIP_CREATE: 'ASSIGNED' })[command.command.operation] };
}
const planningClient = {
  listReturnSites: async () => [returnStation('SIM-A2')],
  returnPlanningPending: () => planPending && structuredClone(planPending),
  returnPlanning: async () => {
    if (scenario === 'planning-denied') throw new CustomerApiError('RESOURCE_NOT_FOUND', 404);
    return structuredClone(planView);
  },
  returnPlanningSubmit: async (_code: string, returnId: string, shipmentId: string, command: ReturnPlanCommand['command'], version: number) => {
    planPending = { accountId: planId(24), stationId, returnId, shipmentId, key: planId(25), command, version };
    if (scenario === 'planning-unknown') throw new CustomerApiError('OUTCOME_UNKNOWN');
    const result = planApply(planPending); planPending = undefined; return result;
  },
  returnPlanningReceipt: async (command: ReturnPlanCommand) => {
    if (!planPending || JSON.stringify(command) !== JSON.stringify(planPending)) throw Error('ORIGINAL_PLAN_REQUIRED');
    const result = planApply(command); planPending = undefined; return result;
  },
};
const stationScreen = /^(approval|planning|station)-/.test(scenario ?? '');
createRoot(document.getElementById('probe')!).render(<div className={stationScreen ? 'iw-app iw-ops' : 'pw-shell'}><section className={stationScreen ? 'ops-view' : 'sd-page'}>{scenario === 'bundle-switch' ? <output aria-label="Return installation switch">{stationReturnsEnabled ? 'enabled' : 'disabled'}</output> : scenario?.startsWith('planning-') ? <BrowserRouter><StationReturnPlanning client={planningClient} /></BrowserRouter> : scenario?.startsWith('approval-') ? <StationReturnApproval client={approvalClient} /> : scenario?.startsWith('station-') ? <StationReturnHandover /> : personal ? <ShipmentReturn shipment={personal} /> : <ShipmentReturn shipment={shipment} context={context} />}</section></div>);
