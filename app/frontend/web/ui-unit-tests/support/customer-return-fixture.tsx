import { createRoot } from 'react-dom/client';
import { ShipmentReturn } from '../../src/customer/ShipmentReturn';
import { customerClient, CustomerApiError, type ReturnCommand } from '../../src/customer/client';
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
  if (operation === 'history') return undefined;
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
const context = { ...toolsContext, permissions: scenario === 'readonly' ? ['shipment.draft.read'] : [...toolsContext.permissions, 'shipment.actions.manage'] };
createRoot(document.getElementById('probe')!).render(<div className="pw-shell"><section className="sd-page"><ShipmentReturn shipment={shipment} context={context} /></section></div>);
