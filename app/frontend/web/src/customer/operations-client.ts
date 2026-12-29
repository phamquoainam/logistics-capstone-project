import { hasOperationsAccess, parseOperationsSites, type OperationsScreen, type OperationsSite } from './operations-access';
import { canReadRegister, dashboardMetrics, registerDetail, registerPage, validRegisterFilter, validRegisterQuery, type ShipmentFilter } from './operations-overview';
import { stationReturnsEnabled, type ReturnLookup } from './return-handover';
import { createPickupDispatch } from './pickup-dispatch';
import { createPickupClient } from './pickup-receiving';
import { shiftHistory, shiftPage, shiftPeople, shiftReceipt, type Row, type Order } from './cashier-assignment-data';
import { handbackPage, handbackDetail } from './station-handback';
import type { HandbackCursor, HandbackSummary, HandbackDetail, HandbackScan, HandbackConfirmation } from './station-handback';
import { parseHandlingReport, parseCaseInbox, parseCaseDetail, parseCaseHistory, parseCaseResult, validCaseCommand } from './linehaul-incident-handling';
import type { CaseCommand } from './linehaul-incident-handling';
import { parseIncidentInbox, parseIncidentReport } from './linehaul-incidents';
import { parseReleaseWorkspace, parseReleaseResult, validReleaseCommand } from './station-delivery-release';
import type { ReleaseCommand } from './station-delivery-release';
import type { AssignmentLoad } from './delivery-assignments';
import { parseEligibilityPage, parseEligibilityDetail } from './destination-delivery-eligibility';
import { parseReattemptReceipt, assignmentUuid, parseAssignmentPage, parseAssignmentLoad, parseAssignmentCandidates, parseAssignmentResult, validAssignmentCommand } from './delivery-assignments';
import type { AssignmentCommand } from './delivery-assignments';
import { parseTrip, parseLifecycleTripPage, parseTripEligible, parseTripDrivers, parseTripResult } from './linehaul-planning';
import type { TripCommand, TripOperation, TripFilters } from './linehaul-planning';
import { parseRoutedHandoverPage, parseRoutedHandoverWorkspace, parseRoutedHandoverResult, validRoutedHandoverCommand } from './linehaul-handover';
import type { RoutedHandoverCommand, HandoverOperation } from './linehaul-handover';
import { parseRoutedIncomingPage, parseRoutedReceivingWorkspace, parseRoutedReceivingResult, validRoutedReceivingCommand } from './linehaul-receiving';
import type { RoutedReceivingCommand as ReceivingCommand, ReceivingOperation } from './linehaul-receiving';
import { createStaffClient } from './staff-client';
import { customerClient, CustomerApiError } from './client';
import type { StationScan, CarrierStationView } from './client';
import type { StationOperationsClient } from './StationOperations';
import { parseIntakeHistory } from './station-history';
import { parseInventoryItem, parseInventoryPage } from './station-inventory';
import { parseSortingLegItem, parseSortingLegPage, parseSortingLegHistory, parseSortingLegResult } from './station-sorting';
import type { SortingItem } from './station-sorting';
import type { SortingRoute } from './station-sorting';
import { manifestReference, manifestSelection, parseManifestPage, parseManifestDetail, parseManifestRoutes, parseManifestEligible, parseManifestResult } from './station-manifest';
import type { ManifestFilters, ManifestCommand, ManifestOperation } from './station-manifest';

const session = createStaffClient({ fetch: (...args) => fetch(...args), now: () => Date.now(), lock: work => navigator.locks ? navigator.locks.request('argopost.ops.session', work) : Promise.reject(new CustomerApiError('UNSUPPORTED_BROWSER')), physicalReturnsTest: stationReturnsEnabled }, 'OPERATIONS');
const sites = new Map<string, string>();
const object = (v: unknown): v is Record<string, unknown> => !!v && typeof v === 'object' && !Array.isArray(v);
const uuid = (v: unknown): v is string => typeof v === 'string' && /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/.test(v) && v !== '00000000-0000-0000-0000-000000000000';
const invalid = () => new CustomerApiError('RESPONSE_INVALID');
function path(code: string, suffix: string) { const id = sites.get(code); if (!id) throw new CustomerApiError('AUTHORITY_REQUIRED'); return 'ops/sites/' + id + suffix; }
function view(value: unknown, code: string, id?: string): CarrierStationView { return customerClient.parseCarrierStationView(value, code, id); }
let currentSites: OperationsSite[] = [];
let latestDirectory: Promise<OperationsSite[]> | undefined;

const listeners = new Set<() => void>();
function publishSites(rows: OperationsSite[]) {
  sites.clear();
  rows.forEach(site => sites.set(site.code, site.id));
  currentSites = rows;
  listeners.forEach(notify => notify());
}
function readDirectory(): Promise<OperationsSite[]> {
  const subject = session.getSnapshot().subject;
  const request: Promise<OperationsSite[]> = session.operationsRequest('ops/sites', parseOperationsSites).then(rows => {
    // Reads queue under the session lock. Never publish the previous screen's grants while the new read waits.
    if (latestDirectory !== request) {
      if (latestDirectory && subject === session.getSnapshot().subject) return latestDirectory;
      throw new CustomerApiError('SESSION_INVALID', 401);
    }
    publishSites(rows);
    return rows;
  }, error => {
    if (latestDirectory === request) publishSites([]);
    throw error;
  });
  latestDirectory = request;
  return request;
}
async function screenSites(screen: OperationsScreen) {
  return (await readDirectory()).filter(site => hasOperationsAccess(site, screen));
}
function canAct(code: string, ...required: string[]) {
  const site = currentSites.find(row => row.code === code);
  return !!site && Date.now() < site.until && (!site.permissions || required.every(p => site.permissions?.includes(p)));
}
const station: StationOperationsClient = {
  listStations: async () => screenSites('station'),
  lookupStationParcel: (code, barcode) => { if (!/^AP-P-[a-f0-9]{32}$/.test(barcode)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED')); return session.operationsRequest(path(code, '/parcels/' + barcode), v => view(v, code)); },
  readStationShipment: (code, id) => { if (!uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED')); return session.operationsRequest(path(code, '/shipments/' + id), v => view(v, code, id)); },
  readStationHistory: (code, id) => { if (!uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED')); return session.operationsRequest(path(code, '/shipments/' + id + '/intake-receipt'), v => parseIntakeHistory(v, code, id, session.getSnapshot().subject?.accountId)); },
  scanStationParcel: (code, barcode, key) => session.operationsRequest(path(code, '/scans'), value => {
    if (!object(value) || Object.keys(value).length !== 6 || !uuid(value.id) || !uuid(value.shipmentId) || !uuid(value.parcelId) || value.stationCode !== code || value.barcode !== barcode || typeof value.scannedAt !== 'string' || !Number.isFinite(Date.parse(value.scannedAt))) throw invalid(); return value as StationScan;
  }, 'POST', { barcode }, key),
  acceptStationShipment: (code, id, scanIds, version, key, measurements) => {
    if (!uuid(id) || ![0, 1].includes(version) || !scanIds.length || scanIds.length > 5 || !scanIds.every(uuid) || new Set(scanIds).size !== scanIds.length) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/shipments/' + id + '/acceptance'), value => { const v = view(value, code, id); if (v.cargo.handling.state !== 'AT_STATION') throw invalid(); return v; }, 'POST', { scanIds, inspection: 'MATCHED', ...(measurements && { measurements }) }, key, version);
  },
  stationReceipt: (code, key) => { if (!uuid(key)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED')); return session.operationsRequest(path(code, '/receipts/' + key), value => {
    if (!object(value) || Object.keys(value).length !== 4 || !['SCAN', 'ACCEPT'].includes(String(value.operation)) || !uuid(value.targetId) || !uuid(value.shipmentId) || value.outcome !== 'COMMITTED') throw invalid(); return value as { operation: 'SCAN' | 'ACCEPT'; targetId: string; shipmentId: string; outcome: 'COMMITTED' };
  }); },
  downloadPilotLabel: (id, code) => { const site = code && sites.get(code); if (!site || !uuid(id)) return Promise.reject(new CustomerApiError('AUTHORITY_REQUIRED')); return session.operationsLabel(site, id); },
  logout: async () => { try { await session.logout(); } finally { sites.clear(); } },
};
session.subscribe(() => {
  if (session.getSnapshot().status !== 'authenticated') {
    latestDirectory = undefined;
    publishSites([]);
  }
});
export const operationsClient = {
  loadWorkspace: readDirectory,
  dashboard: (site: OperationsSite) => {
    if (sites.get(site.code) !== site.id || !canAct(site.code, 'SITE_READ')) throw new CustomerApiError('AUTHORITY_REQUIRED');
    return session.operationsRequest(path(site.code, '/dashboard'), v => dashboardMetrics(v, site.id));
  },
  shipmentRegister: (site: OperationsSite, query: string, status: ShipmentFilter, after?: string) => {
    if (sites.get(site.code) !== site.id || !canReadRegister(site)) throw new CustomerApiError('AUTHORITY_REQUIRED');
    if (!validRegisterQuery(query) || !validRegisterFilter(status) || after !== undefined && !uuid(after)) throw new CustomerApiError('VALIDATION_FAILED');
    const params = new URLSearchParams({ limit: '25' });
    if (after) params.set('after', after);
    if (query) params.set('query', query);
    if (status) params.set('status', status);
    return session.operationsRequest(path(site.code, '/shipment-register?' + params), v => registerPage(v, site.id, 25, status, query, after));
  },
  shipmentDetail: (site: OperationsSite, shipmentId: string) => {
    if (sites.get(site.code) !== site.id || !canReadRegister(site)) throw new CustomerApiError('AUTHORITY_REQUIRED');
    if (!uuid(shipmentId)) throw new CustomerApiError('VALIDATION_FAILED');
    return session.operationsRequest(path(site.code, '/shipment-register/' + shipmentId), v => registerDetail(v, site.id, shipmentId));
  },
  observeSites: (notify: () => void) => { listeners.add(notify); return () => { listeners.delete(notify); }; },
  currentSites: () => currentSites,
  canAct,
  listCounterStations: () => screenSites('counter'),
  stationCounter: session.stationCounter,
  counterLabel: session.counterLabel,
  physicalReturnsEnabled: stationReturnsEnabled,
  returnPlanningPending: session.returnPlanningPending,
  returnPlanning: (code: string, returnId: string, shipmentId: string, manifestId: string | null = null, afterManifest: string | null = null) => session.returnPlanning({
    accountId: session.getSnapshot().subject?.accountId ?? '', stationId: sites.get(code) ?? '', returnId, shipmentId }, { manifestId, afterManifest }),
  returnPlanningSubmit: (code: string, returnId: string, shipmentId: string, command: import('./return-planning').ReturnPlanInput, version: number) => session.returnPlanningCommand({
    accountId: session.getSnapshot().subject?.accountId ?? '', stationId: sites.get(code) ?? '', returnId, shipmentId, command, version, key: crypto.randomUUID() }),
  returnPlanningReceipt: (command: import('./return-planning').ReturnPlanCommand) => session.returnPlanningCommand(command, true),
  returnApprovalPending: session.returnApprovalPending,
  returnApprovalCurrent: (code: string, returnId: string) => session.returnApproval({
    accountId: session.getSnapshot().subject?.accountId ?? '', stationId: sites.get(code) ?? '', returnId }, 'current'),
  returnApprovalSubmit: (code: string, returnId: string) => session.returnApproval({
    accountId: session.getSnapshot().subject?.accountId ?? '', stationId: sites.get(code) ?? '', returnId }, 'approve', crypto.randomUUID()),
  returnApprovalReceipt: (command: import('./return-handover').ReturnApprovalCommand) => session.returnApproval(command, 'receipt', command.key),
  returnHandoverPending: session.returnHandoverPending,
  returnHandoverCurrent: (code: string, owner: ReturnLookup) => {
    const site = sites.get(code);
    if (!site) return Promise.reject(new CustomerApiError('AUTHORITY_REQUIRED'));
    return session.returnHandoverCurrent(owner, site);
  },
  returnHandoverComplete: session.returnHandoverComplete,
  returnHandoverReceipt: session.returnHandoverReceipt,
  pickupDispatch: createPickupDispatch(session, code => sites.get(code)),
  listPickupDispatchStations: () => screenSites('pickup-requests'),
  pickup: createPickupClient(session.operationsRequest, code => sites.get(code)),
  listPickupSites: () => screenSites('pickup-receiving'),
  cashierStations: () => screenSites('cashier-shifts'),
  cashierCandidates: (site: string) => session.cashierShiftRequest(site,'candidates',{},shiftPeople),
  cashierShifts: (site: string, after: string | null) => session.cashierShiftRequest(site,'list',{ after },v => shiftPage(v,after)),
  cashierHistory: (site: string, row: Row) => session.cashierShiftRequest(site,'history',
    { shiftId: row.shift.id, shiftVersion: row.shift.version },v => shiftHistory(v,row)),
  cashierCommand: (site: string, order: Order, key: string, recover: boolean) =>
    session.cashierShiftRequest(site,recover ? 'receipt' : 'confirm',order,v => shiftReceipt(v,order),key),
  siteCode: (id: string) => [...sites.entries()].find(([, siteId]) => siteId === id)?.[0],
  incidentSiteCode: (id: string) => operationsClient.siteCode(id),
  listIncidentCases: (code: string, after?: string, limit = 25) => {
    const site = sites.get(code); if (!site || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/linehaul-incident-cases?' + query), value => parseCaseInbox(value, site, limit, after));
  },
  readHandlingReport: (code: string, id: string) => {
    if (!sites.has(code) || !uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/linehaul-incidents/' + id + '?view=INCIDENT_HANDLING_2'), value => parseHandlingReport(value, id));
  },
  readIncidentCase: (code: string, report: string) => {
    const site = sites.get(code); if (!site || !uuid(report)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/linehaul-incidents/' + report + '/handling'), value => parseCaseDetail(value, site, report));
  },
  readIncidentCaseHistory: (code: string, report: string, after?: number, limit = 25) => {
    if (!sites.has(code) || !uuid(report) || after !== undefined && (!Number.isSafeInteger(after) || after < 1) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (after !== undefined) query.set('afterVersion', String(after));
    return session.operationsRequest(path(code, '/linehaul-incidents/' + report + '/handling/history?' + query), value => parseCaseHistory(value, report, after, limit));
  },
  writeIncidentCase: (code: string, key: string, command: CaseCommand) => {
    const site = sites.get(code), actor = session.getSnapshot().subject?.accountId;
    if (!site || !actor || !uuid(key) || !validCaseCommand(command)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/linehaul-incidents/' + command.reportId + '/handling/commands'), value => parseCaseResult(value, key, actor, site, command), 'POST', { action: command.action, reason: command.reason }, key, command.expectedVersion);
  },
  recoverIncidentCase: (code: string, key: string, expected?: CaseCommand) => {
    const site = sites.get(code), actor = session.getSnapshot().subject?.accountId;
    if (!site || !actor || !uuid(key) || expected !== undefined && !validCaseCommand(expected)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/incident-case-commands/' + key), value => { const result = parseCaseResult(value, key, actor, site, expected); if (!result.receipt.replayed) throw invalid(); return result; });
  },
  listIncidentSites: () => screenSites('linehaul-incidents'),
  listLinehaulIncidents: (code: string, trip?: string, after?: string, limit = 25) => {
    const site = sites.get(code);if (!site || trip !== undefined && !uuid(trip) || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) });if (trip) query.set('tripId', trip);if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/linehaul-incidents?' + query), value => parseIncidentInbox(value, site, limit, after, trip));
  },
  readLinehaulIncident: (code: string, id: string) => {
    if (!sites.has(code) || !uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/linehaul-incidents/' + id), value => parseIncidentReport(value, id));
  },
  readDeliveryRelease: (code: string, assignment: AssignmentLoad) => {
    const site = sites.get(code);if (!site || site !== assignment.assignment.siteId || !assignmentUuid(assignment.assignment.id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.deliveryReleaseRequest(path(code, '/delivery-assignments/' + assignment.assignment.id + '/release'), value => parseReleaseWorkspace(value, assignment));
  },
  writeDeliveryRelease: (code: string, assignment: AssignmentLoad, command: ReleaseCommand, key: string) => {
    const site = sites.get(code);if (!site || site !== assignment.assignment.siteId || !assignmentUuid(key) || !validReleaseCommand(command, assignment)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const suffix = '/delivery-assignments/' + command.reference.assignmentId + '/release/' + (command.operation === 'SCAN' ? 'scans' : 'confirm');
    const body = command.operation === 'SCAN' ? command.scan : { loadChecked: command.loadChecked };
    return session.deliveryReleaseRequest(path(code, suffix), value => parseReleaseResult(value, assignment, key, command), 'POST', body, key, command.reference.assignmentVersion);
  },
  prepareHandbackScan: (code: string, detail: HandbackDetail, label: string): HandbackScan => {
    const operator = session.getSnapshot().subject?.accountId;
    const station = sites.get(code);
    if (!operator || !station) throw new CustomerApiError('AUTHORITY_REQUIRED');
    const found = detail.parcels.find(p => label === 'AP-P-' + p.parcel.replaceAll('-', ''));
    if (!found || found.scan) throw new CustomerApiError('VALIDATION_FAILED');
    return Object.freeze({ operator, station, key: crypto.randomUUID(), stationVersion: detail.stationVersion,
      confirmation: detail.summary.confirmation, shipment: detail.summary.shipment, parcel: found.parcel, label });
  },
  handbackScan: async (code: string, input: HandbackScan, action: 'scans' | 'recovery') => {
    if (sites.get(code) !== input.station) throw new CustomerApiError('AUTHORITY_REQUIRED');
    const scan = await session.handbackScan(input, action);
    if (sites.get(code) !== input.station) throw new CustomerApiError('AUTHORITY_REQUIRED');
    return scan;
  },
  prepareHandbackConfirmation: (code: string, detail: HandbackDetail, consent: boolean): HandbackConfirmation => {
    const operator = session.getSnapshot().subject?.accountId;
    const station = sites.get(code);
    if (!operator || !station) throw new CustomerApiError('AUTHORITY_REQUIRED');
    const scanIds = detail.parcels.map(item => item.scan);
    if (!consent || detail.summary.count !== scanIds.length || !scanIds.every(assignmentUuid))
      throw new CustomerApiError('VALIDATION_FAILED');
    return Object.freeze({ operator, station, key: crypto.randomUUID(), stationVersion: detail.stationVersion,
      confirmation: detail.summary.confirmation, shipment: detail.summary.shipment,
      scanIds: Object.freeze(scanIds), confirmed: true });
  },
  handbackConfirmation: async (code: string, input: HandbackConfirmation, action: 'confirm' | 'recovery') => {
    if (sites.get(code) !== input.station) throw new CustomerApiError('AUTHORITY_REQUIRED');
    const receipt = await session.handbackConfirmation(input, action);
    if (sites.get(code) !== input.station) throw new CustomerApiError('AUTHORITY_REQUIRED');
    return receipt;
  },
  listHandbacks: (code: string, cursor?: HandbackCursor) => {
    const site = sites.get(code);
    if (!site) return Promise.reject(new CustomerApiError('AUTHORITY_REQUIRED'));
    return session.handbackRead(site, cursor, value => {
      if (sites.get(code) !== site) throw new CustomerApiError('AUTHORITY_REQUIRED');
      return handbackPage(value, cursor);
    });
  },
  readHandback: (code: string, version: number, selected: HandbackSummary) => {
    const site = sites.get(code);
    if (!site) return Promise.reject(new CustomerApiError('AUTHORITY_REQUIRED'));
    return session.handbackRead(site, selected.confirmation, value => {
      if (sites.get(code) !== site) throw new CustomerApiError('AUTHORITY_REQUIRED');
      return handbackDetail(value, version, selected);
    });
  },
  listAssignmentSites: () => screenSites('delivery-assignments'),
  listDeliveryAssignments: (code: string, after?: string, limit = 25) => {
    const site = sites.get(code); if (!site || after !== undefined && !assignmentUuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (after) query.set('after', after);
    return session.deliveryAssignmentRequest(path(code, '/delivery-assignments?' + query), value => parseAssignmentPage(value, site, limit, after));
  },
  readDeliveryAssignment: (code: string, id: string) => {
    const site = sites.get(code); if (!site || !assignmentUuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.deliveryAssignmentRequest(path(code, '/delivery-assignments/' + id), value => parseAssignmentLoad(value, site, id));
  },
  deliveryReattempt: (code: string, assignment: AssignmentLoad, parcel: string, key: string, lookup: boolean) => {
    const site = sites.get(code), selected = assignment.assignment.items.find(item => item.binding.parcelId === parcel);
    if (!site || site !== assignment.assignment.siteId || !selected || !assignmentUuid(key)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.deliveryReattemptRequest(site, assignment.assignment.id, assignment.assignment.version, key,
      selected.binding, lookup, value => parseReattemptReceipt(value, assignment.assignment.id));
  },
  deliveryAssignmentCandidates: (code: string, after?: string, limit = 25) => {
    if (!sites.has(code) || after !== undefined && !assignmentUuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (after) query.set('after', after);
    return session.deliveryAssignmentRequest(path(code, '/delivery-assignment-candidates?' + query), value => parseAssignmentCandidates(value, limit, after));
  },
  writeDeliveryAssignment: (code: string, expectedSite: string, command: AssignmentCommand, key: string) => {
    const site = sites.get(code); if (!site || site !== expectedSite || !assignmentUuid(key) || !validAssignmentCommand(command) || command.operation !== 'CREATE' && command.previous.siteId !== site) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const suffix = command.operation === 'CREATE' ? '/delivery-assignments' : '/delivery-assignments/' + command.previous.id + (command.operation === 'REASSIGN' ? '/reassign' : '/revoke');
    const body = command.operation === 'CREATE' ? { courierId: command.courierId, items: command.items.map(item => ({ ...item.binding, custodyVersion: item.custodyVersion })) } : command.operation === 'REASSIGN' ? { courierId: command.courierId } : {};
    return session.deliveryAssignmentRequest(path(code, suffix), value => parseAssignmentResult(value, site, key, command), 'POST', body, key, command.operation === 'CREATE' ? undefined : command.previous.version);
  },
  listEligibilitySites: () => screenSites('delivery-eligibility'),
  listEligibility: (code: string, parcel?: string, after?: string, limit = 25) => {
    const site = sites.get(code);
    if (!site || parcel !== undefined && !uuid(parcel) || after !== undefined && !uuid(after) || parcel !== undefined && after !== undefined || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (parcel) query.set('parcelId', parcel); if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/delivery-eligibility?' + query), v => parseEligibilityPage(v, site, code, limit, after, parcel));
  },
  readEligibility: (code: string, parcel: string) => {
    const site = sites.get(code); if (!site || !uuid(parcel)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/delivery-eligibility/' + parcel), v => parseEligibilityDetail(v, site, code, parcel));
  },
  listManifestSites: () => screenSites('manifests'),
  listTransferSites: () => screenSites('transfers'),
  listSortingSites: () => screenSites('sorting'),
  listHandoverSites: () => screenSites('handovers'),
  listHandbackSites: () => screenSites('handbacks'),
  listReturnSites: () => screenSites('returns'),
  listReturnHandoverSites: async () => (await screenSites('returns')).filter(site => canAct(site.code, 'RETURN_HANDOVER_CONFIRM')),
  listInventorySites: () => screenSites('inventory'),
  listReceivingSites: () => screenSites('receiving'),
  listIncoming: (code: string, after?: string, limit = 25) => {
    const site = sites.get(code);if (!site || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) });if (after) query.set('after', after);
    query.set('view', 'ROUTING_2');
    return session.operationsRequest(path(code, '/incoming-trips?' + query), value => parseRoutedIncomingPage(value, site, limit, after));
  },
  readReceiving: (code: string, id: string) => {
    const site = sites.get(code);if (!site || !uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/transfers/' + id + '/receiving?view=ROUTING_2'), value => parseRoutedReceivingWorkspace(value, site, id));
  },
  writeReceiving: (code: string, operation: ReceivingOperation, command: ReceivingCommand, key: string) => {
    const site = sites.get(code);if (!site || !uuid(key) || !validRoutedReceivingCommand(operation, command)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const suffix = '/transfers/' + command.tripId + '/receiving/' + ({ SCAN: 'scans', RECONCILE: 'reconciliations', CONFIRM: 'confirmations' }[operation]);
    const payload = operation === 'SCAN' ? command.scan : operation === 'RECONCILE' ? { scanIds: command.scanIds, damagedParcelIds: command.damagedParcelIds } : { scanIds: command.scanIds };
    const body = { ...payload, routing: command.routing };
    return session.operationsRequest(path(code, suffix + '?view=ROUTING_2'), value => parseRoutedReceivingResult(value, site, key, operation, command), 'POST', body, key, command.expectedVersion);
  },
  receivingCommand: (code: string, key: string, operation: ReceivingOperation, command: ReceivingCommand) => {
    const site = sites.get(code);if (!site || !uuid(key) || !validRoutedReceivingCommand(operation, command)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/receiving-commands/' + key + '?view=ROUTING_2'), value => parseRoutedReceivingResult(value, site, key, operation, command));
  },
  listHandovers: (code: string, after?: string, limit = 25) => {
    const site = sites.get(code);if (!site || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) });if (after) query.set('after', after);
    query.set('view', 'ROUTING_2');
    return session.operationsRequest(path(code, '/handovers?' + query), value => parseRoutedHandoverPage(value, site, limit, after));
  },
  readHandover: (code: string, id: string) => {
    const site = sites.get(code);if (!site || !uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/transfers/' + id + '/handover?view=ROUTING_2'), value => parseRoutedHandoverWorkspace(value, site, id));
  },
  writeHandover: (code: string, operation: HandoverOperation, command: RoutedHandoverCommand, key: string) => {
    const site = sites.get(code);if (!site || !uuid(key) || !validRoutedHandoverCommand(operation, command)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const suffix = '/transfers/' + command.tripId + '/handover/' + (operation === 'SCAN' ? 'scans' : 'confirmations');
    const body = { ...(command.scan ? { kind: command.scan.kind, value: command.scan.value } : {}), routing: command.routing };
    return session.operationsRequest(path(code, suffix + '?view=ROUTING_2'), value => parseRoutedHandoverResult(value, site, key, operation, command), 'POST', body, key, command.expectedVersion);
  },
  handoverCommand: (code: string, key: string, operation: HandoverOperation, command: RoutedHandoverCommand) => {
    const site = sites.get(code);if (!site || !uuid(key) || !validRoutedHandoverCommand(operation, command)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/handover-commands/' + key + '?view=ROUTING_2'), value => parseRoutedHandoverResult(value, site, key, operation, command));
  },
  listTransfers: (code: string, filters: TripFilters = {}, after?: string, limit = 25) => {
    const site = sites.get(code);if (!site || after !== undefined && !uuid(after) || filters.driverId !== undefined && !uuid(filters.driverId) || filters.code !== undefined && (!filters.code.trim() || filters.code.trim() !== filters.code || filters.code.length > 80) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) });if (after) query.set('after', after);if (filters.code) query.set('code', filters.code);if (filters.driverId) query.set('driverId', filters.driverId);
    query.set('view', 'LIFECYCLE_2');
    return session.operationsRequest(path(code, '/transfers?' + query), value => parseLifecycleTripPage(value, site, filters, limit, after));
  },
  readTransfer: (code: string, id: string) => {
    const site = sites.get(code);if (!site || !uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/transfers/' + id), value => parseTrip(value, site, id));
  },
  transferEligible: (code: string, after?: string, limit = 25) => {
    const site = sites.get(code);if (!site || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) });if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/transfers/eligible-manifests?' + query), value => parseTripEligible(value, site, limit, after));
  },
  transferDrivers: (code: string, manifest: string, after?: string, limit = 25) => {
    if (!sites.has(code) || !uuid(manifest) || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ manifestId: manifest, limit: String(limit) });if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/transfers/drivers?' + query), value => parseTripDrivers(value, limit, after));
  },
  writeTransfer: (code: string, operation: TripOperation, command: TripCommand, key: string) => {
    const site = sites.get(code);
    if (!site || !uuid(key) || !uuid(command.driverId) || !Number.isSafeInteger(command.expectedVersion) || command.expectedVersion < 0 || command.expectedVersion >= Number.MAX_SAFE_INTEGER || !['CREATE', 'REASSIGN'].includes(operation) || (operation === 'CREATE' ? command.tripId !== null || command.expectedVersion !== 0 || !uuid(command.manifestId) || !uuid(command.sealId) || !Number.isSafeInteger(command.manifestVersion) || command.manifestVersion < 1 : !uuid(command.tripId) || command.expectedVersion < 1 || command.manifestId !== null || command.sealId !== null || command.manifestVersion !== 0)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const suffix = operation === 'CREATE' ? '/transfers' : '/transfers/' + command.tripId + '/assignment';
    const body = operation === 'CREATE' ? { manifestId: command.manifestId, manifestVersion: command.manifestVersion, sealId: command.sealId, driverId: command.driverId } : { driverId: command.driverId };
    return session.operationsRequest(path(code, suffix), value => parseTripResult(value, site, key, operation, command), 'POST', body, key, command.expectedVersion);
  },
  transferCommand: (code: string, key: string, operation: TripOperation, command: TripCommand) => {
    const site = sites.get(code);if (!site || !uuid(key)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/transfer-commands/' + key), value => parseTripResult(value, site, key, operation, command));
  },

  listManifests: (code: string, filters: ManifestFilters = {}, after?: string, limit = 25) => {
    const site = sites.get(code);
    if (!site || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50 || filters.code !== undefined && !/^AP-M-[0-9a-f]{32}$/.test(filters.code) || filters.state !== undefined && !['DRAFT', 'SEALED'].includes(filters.state) || filters.linkId !== undefined && !uuid(filters.linkId) || filters.destinationSiteId !== undefined && !uuid(filters.destinationSiteId)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (after) query.set('after', after);
    for (const [key, value] of Object.entries(filters)) if (value !== undefined) query.set(key, value);
    return session.operationsRequest(path(code, '/manifests?' + query), value => parseManifestPage(value, site, filters, limit, after));
  },
  readManifest: (code: string, id: string) => {
    const site = sites.get(code); if (!site || !uuid(id)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/manifests/' + id), value => parseManifestDetail(value, site, id));
  },
  manifestRoutes: (code: string, after?: string, limit = 25) => {
    const site = sites.get(code); if (!site || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/manifests/routes?view=LEG_2&' + query), value => parseManifestRoutes(value, site, limit, after));
  },
  manifestEligible: (code: string, route: SortingRoute, manifestId?: string, barcode?: string, after?: string, limit = 25) => {
    const site = sites.get(code);
    if (!site || route.originSiteId !== site || !uuid(route.destinationSiteId) || !uuid(route.linkId) || ![route.linkVersion, route.originSiteVersion, route.destinationSiteVersion].every(value => Number.isSafeInteger(value) && value > 0) || manifestId !== undefined && !uuid(manifestId) || barcode !== undefined && !/^AP-P-[0-9a-f]{32}$/.test(barcode) || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); for (const [key, value] of Object.entries(manifestReference(route))) query.set(key, String(value));
    if (manifestId) query.set('manifestId', manifestId); if (barcode) query.set('barcode', barcode); if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/manifests/eligible?view=LEG_2&' + query), value => parseManifestEligible(value, limit, after, barcode));
  },
  writeManifest: (code: string, operation: ManifestOperation, command: ManifestCommand, key: string) => {
    const site = sites.get(code);
    if (!site || !uuid(key) || command.route.originSiteId !== site || !['CREATE', 'REPLACE', 'SEAL'].includes(operation) || !Number.isSafeInteger(command.expectedVersion) || (operation === 'CREATE' ? command.manifestId !== null || command.expectedVersion !== 0 : !uuid(command.manifestId) || command.expectedVersion < 1) || command.items.length > 200 || new Set(command.items.map(row => row.parcelId)).size !== command.items.length) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const suffix = operation === 'CREATE' ? '/manifests' : '/manifests/' + command.manifestId + (operation === 'SEAL' ? '/seal' : '/items');
    const body = { route: manifestReference(command.route), items: command.items.map(manifestSelection).sort((left, right) => left.parcelId.localeCompare(right.parcelId)) };
    return session.operationsRequest(path(code, suffix + '?view=LEG_2'), value => parseManifestResult(value, site, key, session.getSnapshot().subject?.accountId, operation, command), 'POST', body, key, command.expectedVersion);
  },
  manifestCommand: (code: string, key: string, operation: ManifestOperation, command: ManifestCommand) => {
    const site = sites.get(code); if (!site || !uuid(key)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/manifests/commands/' + key), value => parseManifestResult(value, site, key, session.getSnapshot().subject?.accountId, operation, command));
  },
  listSorting: (code: string, barcode?: string, after?: string, limit = 25) => {
    const site = sites.get(code); if (!site || barcode !== undefined && !/^AP-P-[a-f0-9]{32}$/.test(barcode) || after !== undefined && !uuid(after) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (barcode) query.set('barcode', barcode); if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/sorting?view=LEG_2&' + query), v => parseSortingLegPage(v, site, code, limit, after, barcode));
  },
  readSorting: (code: string, parcel: string) => {
    const site = sites.get(code); if (!site || !uuid(parcel)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/sorting/' + parcel + '?view=LEG_2'), v => parseSortingLegItem(v, site, code, parcel));
  },
  sortingHistory: (code: string, parcel: string, before?: number, limit = 25) => {
    const site = sites.get(code); if (!site || !uuid(parcel) || before !== undefined && (!Number.isSafeInteger(before) || before < 1) || !Number.isSafeInteger(limit) || limit < 1 || limit > 50) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (before !== undefined) query.set('beforeVersion', String(before));
    return session.operationsRequest(path(code, '/sorting/' + parcel + '/history?view=LEG_2&' + query), v => parseSortingLegHistory(v, site, code, parcel, limit, before));
  },
  confirmSorting: (code: string, item: SortingItem, reason: string | null, key: string) => {
    const site = sites.get(code), version = item.expectedDecisionVersion ?? item.currentDecision?.version ?? 0;
    if (!site || item.siteId !== site || item.stationCode !== code || !uuid(key)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const r = item.proposedRoute, body = { parcelId: item.parcelId, handlingVersion: item.handlingVersion, route: { destinationSiteId: r.destinationSiteId, destinationSiteVersion: r.destinationSiteVersion, originSiteVersion: r.originSiteVersion, linkId: r.linkId, linkVersion: r.linkVersion }, reason };
    return session.operationsRequest(path(code, '/sorting-decisions?view=LEG_2'), v => parseSortingLegResult(v, site, code, key, session.getSnapshot().subject?.accountId, item.parcelId, version), 'POST', body, key, version);
  },
  sortingCommand: (code: string, key: string, parcel?: string, expected?: number) => {
    const site = sites.get(code); if (!site || !uuid(key) || parcel !== undefined && !uuid(parcel)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/commands/' + key + '?view=LEG_2'), v => parseSortingLegResult(v, site, code, key, session.getSnapshot().subject?.accountId, parcel, expected));
  },
  listInventory: (code: string, barcode?: string, after?: string, limit = 25) => {
    const siteId = sites.get(code);
    if (!siteId || barcode !== undefined && !/^AP-P-[a-f0-9]{32}$/.test(barcode) || after !== undefined && !uuid(after) || !Number.isInteger(limit) || limit < 1 || limit > 100) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    const query = new URLSearchParams({ limit: String(limit) }); if (barcode) query.set('barcode', barcode); if (after) query.set('after', after);
    return session.operationsRequest(path(code, '/inventory?' + query.toString()), value => parseInventoryPage(value, siteId, code, limit, after, barcode));
  },
  readInventory: (code: string, parcelId: string) => {
    const siteId = sites.get(code); if (!siteId || !uuid(parcelId)) return Promise.reject(new CustomerApiError('VALIDATION_FAILED'));
    return session.operationsRequest(path(code, '/inventory/' + parcelId), value => parseInventoryItem(value, siteId, code, parcelId));
  }, ...station, initialize: session.initialize, subscribe: session.subscribe, getSnapshot: session.getSnapshot, login: session.login, accept: session.accept };
