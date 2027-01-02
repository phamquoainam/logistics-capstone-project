import { parseReturnHandover, validReturnLookup, validReturnCommand, type ReturnLookup, type ReturnHandoverCommand } from './return-handover';
import { quoteMatchesParcels } from './shipping-entry';
import { trackingQuery, decodeLinehaulTimeline, deliveryTrackingQuery, decodeDeliveryTimeline, decodeAfterSales, type LinehaulSchema } from './shipment-tracking';
import { MAX_NOTICE_PAGE, noticeId, decodeNoticePage, decodeNoticeUnread, decodeNoticeRead, decodeNoticeCapability } from './shipment-notices';
import type { NoticeScope, ShipmentNotice } from './shipment-notices';
import { claimEvidence, claimEvidenceList, evidenceTransfer } from './claim-evidence';
import { applicationId, parseApplicationRequirements, parseApplicationEvidence } from './application-workflow-data';
import type { EvidencePurpose } from './application-workflow-data';
import type { ClaimEvidence } from './claim-evidence';
import { claimDetail, claimPage, claimReport, claimNotices } from './claim-intake-data';
import { organizationTicket, organizationTicketPage, organizationTicketDetail, organizationTicketAssignment, organizationSupportReceipt, organizationSupportMembers, organizationSupportHistory, organizationSupportReport, organizationSupportPreferences, organizationSupportNotices, organizationSupportNotice } from './organization-support-data';
import type { OrganizationTicketQuery, OrganizationTicketCreate, OrganizationTicketOperation } from './organization-support-data';
import { teamMembers, teamMember, teamRoleTemplates, teamDecision, teamInvitations, teamInvitation, teamAudits } from './organization-team-data';
import { withTeamInvitation } from './team-invitation-proof';
import type { TeamQuery, TeamInvitationQuery, TeamInvitationInput, TeamInvitation, TeamMemberDetail, TeamGrant, TeamAuditQuery } from './organization-team-data';
import { parseParcelPreparation, parsePreparationPage, parseHandoverBatch, parseBatchPage, parseWorkReceipt } from './merchant-facility-work-data';
import type { WorkOperation, WorkCheck, ParcelPreparation, HandoverBatch } from './merchant-facility-work-data';
import { parseFacility, parseFacilityPage, parseFacilityDefault, parseFacilityTeam, parseFacilityReceipt } from './merchant-facilities-data';
import type { FacilityInput, MerchantFacility, FacilityOperation, FacilityResponsibility } from './merchant-facilities-data';
import { parseTaskDetail, parseTaskPage, parseTaskReceipt, parseTaskNotice, parseTaskNotices } from './organization-actions-data';
import type { ActionOperation, TaskInput } from './organization-actions-data';
import { parseOrganizationContact, parseOrganizationContactPage, parseContactDefault, parseContactReceipt, parseContactImport, parseContactExport, contactId } from './organization-contacts-data';
import type { OrganizationContactInput, OrganizationContact, ContactOperation } from './organization-contacts-data';
import { parseBusinessContexts, parseBusinessReport } from './business-data';
import type { BusinessContext } from './business-data';
import { managementId, parseAssignment, parseAssignmentMembers, parseAssignmentReceipt, parseInternalHistory, parseOrganizationExport, parseOrganizationPage } from './business-management-data';
import { parseOperationsReport, parseFinanceReport, parseReportExport, parseReportHistory } from './business-report-data';
import { acceptRecoveryGrant, beginOtp, clearEntryProof, getOtpChallenge, getVerificationLocator, withEntryProof } from './entry-proof';
import { parseAnalytics, parseShippingReport } from './analytics-data';
import { supportDetail, supportPage, supportReceipt, supportSummary } from './support-ticket-data';
import type { SupportCreate, SupportOperation } from './support-ticket-data';
export type Subject = { accountId: string; displayName: string; verifiedEmail: string; securityVersion: number };
export type ProfileInput = { displayName: string; preferredLanguage: 'vi' | 'en'; businessContactEmail?: string; businessContactPhone?: string };
export type CustomerProfile = ProfileInput & { id: string; accountId: string; version: number };
export type VersionedProfile = { profile: CustomerProfile; etag: string };
export type Enrollment = { email: string; password: string; displayName: string; phone: string; consentVersion: string };
export type ApplicationAddress = { country: string; administrativeArea: string; locality: string; addressLine: string };
export type ApplicationDraft = { entityType?: 'COMPANY' | 'HOUSEHOLD_BUSINESS'; jurisdiction?: string; registeredName?: string; legalIdentifier?: string; registeredAddress?: ApplicationAddress; operatingAddress?: ApplicationAddress; representativeName?: string; representativeEmail?: string; representativeRelationship?: string; businessContactAttestationId?: string; evidenceIds?: string[]; declarations?: { accuracy: true; representation: true; consentVersion: string } };
export type MerchantApplication = { id: string; applicantAccountId: string; state: 'DRAFT' | 'SUBMITTED' | 'UNDER_REVIEW' | 'NEEDS_INFORMATION' | 'APPROVED' | 'REJECTED' | 'WITHDRAWN'; revision: number; version: number; draft?: ApplicationDraft; submission?: ApplicationDraft; reviewRegionId?: string; informationRequest?: string; organizationId?: string };
export type VersionedApplication = { application: MerchantApplication; etag: string };
export type ApplicationPage = { items: MerchantApplication[]; page: number; size: number; hasNext: boolean };
export type AddressInput = { kind: 'SENDER' | 'RECIPIENT'; label?: string; contactName: string; contactPhone: string; address: ApplicationAddress; isDefault: boolean };
export type PersonalAddress = AddressInput & { id: string; accountId: string; verificationStatus: 'UNVERIFIED'; version: number; createdAt: string; updatedAt: string };
export type AddressPage = { items: PersonalAddress[]; page: number; size: number; hasNext: boolean };
export type VersionedAddress = { address: PersonalAddress; etag: string };
export type AddressOperation = 'createPersonalAddress' | 'updatePersonalAddress' | 'archivePersonalAddress';
export type DraftContact = { name: string; phone: string; address: ApplicationAddress };
export type DraftParcel = { description: string; quantity: number; weightGrams: number; lengthMm: number; widthMm: number; heightMm: number; declaredValueVnd: number };
export type ShippingDraftInput = { reference?: string | null; instructions?: string | null; sender: DraftContact; recipient: DraftContact; parcels: DraftParcel[] };
export type BusinessPreparationInput = ShippingDraftInput & { facilityId?: string | null; sourceChannel?: string | null; sourceOrderReference?: string | null };
export type BusinessPreparation = { id: string; organizationId: string; facilityId: string | null; creatorAccountId: string; state: 'DRAFT' | 'ARCHIVED' | 'BOOKED'; preparationState: 'DRAFT'; version: number; input: ShippingDraftInput; sourceChannel: string | null; sourceOrderReference: string | null; createdAt: string; updatedAt: string; allowedActions: ('UPDATE' | 'ARCHIVE')[] };
export type BusinessPreparationPage = { items: BusinessPreparation[]; page: number; size: 20; hasNext: boolean };
export type BusinessPreparationOperation = 'CREATE' | 'UPDATE' | 'ARCHIVE' | 'IMPORT_PREVIEW' | 'IMPORT_COMMIT';
export type BusinessImportRow = { rowNumber: number; state: 'VALID' | 'INVALID' | 'CREATED' | 'CONFLICT'; input: BusinessPreparationInput | null; errors: { rowNumber: number; field: string; code: string }[]; preparationId: string | null; version: number };
export type BusinessImportJob = { id: string; organizationId: string; facilityId: string | null; creatorAccountId: string; templateVersion: 'BUSINESS_CSV_V1'; state: 'PREVIEW' | 'PARTIAL' | 'COMPLETED'; version: number; totalRows: number; validRows: number; invalidRows: number; createdRows: number; conflictRows: number; createdAt: string; updatedAt: string; rows: BusinessImportRow[]; page: number; size: 20; hasNext: boolean };
export type ShippingDraft = { id: string; accountId: string; ownerType: 'PERSONAL'; state: 'DRAFT'; input: ShippingDraftInput; version: number; createdAt: string; updatedAt: string };
export type ShippingDraftPage = { items: ShippingDraft[]; page: number; size: number; hasNext: boolean };
export type DraftOperation = 'createShippingDraft' | 'updateShippingDraft' | 'archiveShippingDraft';
export type ManagementPage = { schemaVersion: 'PERSONAL_MANAGEMENT_1'; generatedAt: string; timeZone: 'Asia/Ho_Chi_Minh'; summary: { totalShipments: string; waitingForHandover: string; atStation: string }; total: string; page: number; size: 20; hasNext: boolean; items: { record: PilotShipmentView; status: 'WAITING_FOR_HANDOVER' | 'AT_STATION' }[] };
export type PilotRoute = { datasetVersion: string; originCode: string; destinationCode: string; classification: 'INTRA' | 'INTER' | 'LOCAL'; dropOffCode: string };
export type PickupTime = { startsAt: string; endsAt: string; zoneId: string };
export type PickupStatus = PickupTime & { version: number; cancelled: boolean; changeAllowed: boolean; recordedAt: string; recovery?: 'PENDING' | 'AVAILABLE' };
export type PickupEdit = { key: string; expected: number; slot?: PickupSlot; consent?: boolean };
export type PickupSlot = PickupTime & { slotId: string; slotVersion: number };
export type PickupSummary = PickupTime & { surchargeVnd: number };
export type PickupPage = { items: PickupSlot[]; page: number; hasMore: boolean };
export type ExtraService = 'ROAD_ECO' | 'ROAD_EXPRESS';
export type PilotCatalog = { codMaximumVnd?: number; pickupCodEnabled?: true; roadOptionsEnabled?: true; dropOffOffers?: Partial<Record<ExtraService, PilotCatalog['tariff']>>; pickupEnabled?: true; simulation: true; serviceCode: 'ROAD_STANDARD'; quoteEnabled: true; bookingEnabled: true; coverage: { datasetVersion: string; namespace: string; provenance: 'SIMULATION'; effectiveFrom: string; areas: { code: string; region: string; label: string; dropOffCode: string }[]; routes: PilotRoute[] }; tariff: { local?: { firstVnd: number; stepVnd: number }; version: string; intraFirstVnd: number; intraStepVnd: number; interFirstVnd: number; interStepVnd: number; stepGrams: number; volumetricDivisor: number; maxParcels: number; maxActualGrams: number; maxDimensionMm: number; maxGirthMm: number; ttlSeconds: number; taxTreatment: 'SIMULATION_NOT_TAX_INVOICE' }; paymentMethod: 'CASH_ON_HANDOVER'; payer: 'SENDER'; paymentCollectionEnabled: false };
export type PilotQuote = { id: string; accountId: string; draftId: string; draftVersion: number; tariffVersion: string; route: Omit<PilotRoute, 'dropOffCode'> & { dropOffCode: string | null }; parcels: { weightGrams: number; lengthMm: number; widthMm: number; heightMm: number }[]; feeLines: { parcelNumber: number; actualGrams: number; chargeableGrams: number; feeVnd: number }[]; totalVnd: number; taxTreatment: 'SIMULATION_NOT_TAX_INVOICE'; createdAt: string; expiresAt: string; consumedBy: string | null };
export type PilotQuoteView = { codAmountVnd?: number; pickup?: PickupSummary; quote: PilotQuote; usable: boolean; serverTime: string };
export type BusinessQuote = Omit<PilotQuote, 'accountId' | 'draftId' | 'draftVersion'> & { organizationId: string; facilityId: string | null; creatorAccountId: string; preparationId: string; preparationVersion: number; contractId: string; contractVersion: number };
export type BusinessQuoteView = { codAmountVnd?: number; pickup?: PickupSummary; quote: BusinessQuote; usable: boolean; serverTime: string };
export type BusinessCatalog = Omit<PilotCatalog, 'quoteEnabled' | 'bookingEnabled' | 'tariff'> & { quoteEnabled: boolean; bookingEnabled: boolean; tariff: PilotCatalog['tariff'] | null; contract: { id: string; organizationId: string; version: number; tariffVersion: string; state: 'ACTIVE' | 'SUSPENDED'; effectiveFrom: string; effectiveTo: string | null } | null };
export type BusinessShipmentView = { codAmountVnd?: number; pickup?: PickupSummary; simulation: true; shipment: Omit<PilotShipment, 'accountId' | 'draftId' | 'draftVersion' | 'quote'> & { organizationId: string; facilityId: string | null; creatorAccountId: string; preparationId: string; preparationVersion: number; quote: BusinessQuote }; obligation: Omit<PilotShipmentView['obligation'], 'accountId' | 'policyVersion'> & { organizationId: string; facilityId: string | null; policyVersion: 'BR13-BUSINESS-LOCAL-01' } };
export type PilotShipment = { id: string; accountId: string; code: string; draftId: string; draftVersion: number; bookingState: 'CONFIRMED'; carrierState: 'NOT_ACCEPTED'; input: ShippingDraftInput; quote: PilotQuote; totalVnd: number; createdAt: string; parcels: { id: string; parcelNumber: number; facts: DraftParcel }[] };
export type PilotShipmentView = { codAmountVnd?: number; pickup?: PickupSummary; simulation: true; shipment: PilotShipment; obligation: { id: string; accountId: string; shipmentId: string; quoteId: string; amountVnd: number; currency: 'VND'; state: 'UNPAID'; payer: 'SENDER'; method: 'CASH_ON_HANDOVER'; policyVersion: 'BR13-LOCAL-PILOT-01'; createdAt: string } };
export type PilotShipmentPage = { items: PilotShipmentView[]; page: number; size: number; hasNext: boolean };
export type PilotHandling = { shipmentId: string; state: 'WAITING_FOR_HANDOVER' | 'AT_STATION'; version: 0 | 1; parcels: { parcelId: string; parcelNumber: number; barcode: string; state: 'NOT_ACCEPTED' | 'AT_STATION' }[]; events: { id: string; type: 'CARRIER_ACCEPTED_AT_STATION'; stationCode: string; occurredAt: string; provenance: 'SIMULATION' }[]; labelAvailable: true; simulation: true };
export type Station = { code: string; datasetVersion: 'ARGO-SIM-COVERAGE-1'; assignmentVersion: number; permission: 'STATION_INTAKE'; acceptanceEnabled: true };
export type StationScan = { id: string; shipmentId: string; parcelId: string; barcode: string; stationCode: string; scannedAt: string };
export type StationView = { cargo: { shipment: PilotShipment; handling: PilotHandling }; scans: StationScan[]; paymentState: 'UNPAID'; simulation: true; policyVersion: 'BR13-LOCAL-INTAKE-01' };
export type CarrierCargo = { shipmentId: string; shipmentCode: string; ownerType: 'PERSONAL' | 'BUSINESS'; accountId: string | null; organizationId: string | null; facilityId: string | null; quoteId: string; totalVnd: number; createdAt: string; input: ShippingDraftInput; route: PilotRoute; parcels: PilotShipment['parcels']; handling: PilotHandling };
export type StationMeasurement = { scanId: string; weightGrams: number; lengthMm: number; widthMm: number; heightMm: number };
export type CarrierStationView = { serviceCode?: ExtraService; firstAttemptDue?: string; cargo: CarrierCargo; scans: StationScan[]; paymentState: 'UNPAID'; simulation: true; policyVersion: 'BR13-LOCAL-INTAKE-01' | 'BR13-BUSINESS-INTAKE-01' };
export type SessionState = Readonly<{ status: 'loading' | 'guest' | 'authenticated'; subject: Subject | null; error: string | null }>;
type Access = { accessToken: string; expiresAt: string; accountId: string };
type Lock = <T>(work: () => Promise<T>) => Promise<T>;
type Ports = { fetch: typeof fetch; lock: Lock; now: () => number; preIntakeTest?: boolean; returnsTest?: boolean; physicalReturnsTest?: boolean };
export type CancellationCommand = {
  accountId: string; shipmentId: string; parcelIds: readonly string[]; key: string;
  business?: { organizationId: string; facilityId: string };
};
export type CancellationReceipt = { id: string; recordedAt: string };
export type ReturnCommand = CancellationCommand;
export type ReturnReceipt = { shipmentId: string; parcelIds: string[]; requestId: string; requestVersion: 1; receiptId: string; recordedAt: string };
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
const record = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v);
const text = (v: unknown, maximum: number): v is string => typeof v === 'string' && v.length > 0 && v.length <= maximum;
const characters = (v: unknown, maximum: number): v is string => typeof v === 'string' && [...v].length > 0 && [...v].length <= maximum;
const version = (v: unknown): v is number => Number.isSafeInteger(v) && (v as number) >= 1;
function exact(v: Record<string, unknown>, required: string[], optional: string[] = []): boolean {
  return required.every(k => Object.hasOwn(v, k)) && Object.keys(v).every(k => required.includes(k) || optional.includes(k));
}
export class CustomerApiError extends Error {
  constructor(readonly code: string, readonly status = 0, readonly retryAfter?: number) { super(code); this.name = 'CustomerApiError'; }
}
const unknown = () => new CustomerApiError('OUTCOME_UNKNOWN');
function malformed(): never { throw new CustomerApiError('RESPONSE_INVALID'); }
const browserLock: Lock = work => {
  if (typeof navigator === 'undefined' || !navigator.locks) return Promise.reject(new CustomerApiError('UNSUPPORTED_BROWSER'));
  return navigator.locks.request('elogistics.customer.session', work);
};
/** Same-origin purpose-specific transport; no persistent token, demo fallback or blind POST retry. */
export function createCustomerClient(ports: Ports = { fetch: (...args) => fetch(...args), lock: browserLock, now: () => Date.now() }) {
  let access: Access | undefined, generation = 0, initialization: Promise<void> | undefined;
  let state: SessionState = Object.freeze({ status: 'loading', subject: null, error: null });
  let pending: { key: string; route: string; body: string; challenge: string } | undefined;
  // Original cancellation binding stays only in the current session memory.
  const cancellations = new Map<string, CancellationCommand | { accountId: string; conflict: true }>();
  const returns = new Map<string, ReturnCommand>();
  const physicalReturns = new Map<string, ReturnHandoverCommand>();
  async function physicalReturnWrite(input: ReturnHandoverCommand, lookup: boolean) {
    const command = structuredClone(input);
    return ports.lock(async () => {
      if (ports.physicalReturnsTest !== true) throw new CustomerApiError('ACTION_UNAVAILABLE');
      if (!validReturnCommand(command)) throw new CustomerApiError('VALIDATION_FAILED');
      const { owner, selected, key, sourceDigest } = command;
      if (state.subject?.accountId !== owner.accountId) throw new CustomerApiError('SESSION_CHANGED');
      const previous = physicalReturns.get(owner.returnId);
      if (previous && (!lookup || previous.key !== key || previous.sourceDigest !== sourceDigest
          || previous.owner.accountId !== owner.accountId || previous.selected.stationId !== selected.stationId
          || previous.selected.stationVersion !== selected.stationVersion || previous.selected.shipmentId !== selected.shipmentId
          || previous.selected.parcelIds.slice().sort().join() !== selected.parcelIds.slice().sort().join())
          || lookup && !previous) throw new CustomerApiError('LOOKUP_REQUIRED');
      await ensureAccess(); const current = generation, challenge = await csrf();
      if (current !== generation || state.subject?.accountId !== owner.accountId) throw new CustomerApiError('SESSION_CHANGED');
      const body = { returnVersion: selected.returnVersion, shipmentId: selected.shipmentId, stationId: selected.stationId,
        stationVersion: selected.stationVersion, parcelIds: [...selected.parcelIds].sort(), sourceDigest, acknowledged: true };
      if (!lookup) physicalReturns.set(owner.returnId, command);
      const { response, value } = await request('customer/returns/' + owner.returnId + (lookup ? '/receipt' : '/confirm'), 'POST',
        JSON.stringify(body), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key }).catch(error => {
        if (current === generation && error instanceof CustomerApiError && [400, 403, 404].includes(error.status)) physicalReturns.delete(owner.returnId);
        throw error;
      });
      if (current !== generation || state.subject?.accountId !== owner.accountId) throw new CustomerApiError('SESSION_CHANGED');
      if (response.headers.get('Cache-Control') !== 'no-store') throw unknown();
      if (lookup && response.status === 204) return undefined;
      if (response.status !== 200) throw unknown();
      const result = parseReturnHandover(value, owner, true);
      if (result.stationId !== selected.stationId || result.stationVersion !== selected.stationVersion) throw unknown();
      physicalReturns.delete(owner.returnId);
      return result;
    });
  }
  const listeners = new Set<() => void>();
  const channel = typeof window !== 'undefined' && typeof BroadcastChannel !== 'undefined' ? new BroadcastChannel('elogistics.customer.session-state') : undefined;
  function publish(next: SessionState) { state = Object.freeze(next); listeners.forEach(f => f()); }
  function forget(error: string | null = null) { access = undefined; generation++; pending = undefined; cancellations.clear(); returns.clear(); physicalReturns.clear(); publish({ status: 'guest', subject: null, error }); }
  if (channel) channel.onmessage = () => forget('SESSION_CHANGED');
  async function request(path: string, method = 'GET', body?: string | FormData, headers: Record<string, string> = {}, maximum = 65536): Promise<{ value: unknown; response: Response }> {
    let response: Response;
    try { response = await ports.fetch('/api/v1/' + path, { method, body, headers: typeof body === 'string' ? { ...headers, 'Content-Type': 'application/json' } : headers, credentials: 'same-origin', mode: 'same-origin', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(30000) }); }
    catch { throw method === 'GET' ? new CustomerApiError('NETWORK_UNAVAILABLE') : unknown(); }
    let value: unknown;
    try {
      const raw = await response.text(); if (raw.length > maximum) malformed();
      if (response.status !== 204) { const type = response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase(); if (type !== 'application/json' && !(headers.Accept === 'application/vnd.argopost.business-management.v2+json' && type === headers.Accept)) malformed(); value = JSON.parse(raw); }
      else if (raw !== '') malformed();
    } catch { throw method === 'GET' ? new CustomerApiError('RESPONSE_INVALID') : unknown(); }
    if (!response.ok) {
      const code = record(value) && typeof value.code === 'string' && /^[A-Z][A-Z0-9_]{0,63}$/.test(value.code) ? value.code : 'REQUEST_REJECTED';
      const retry = Number(response.headers.get('Retry-After'));
      if (response.status === 401 && access) forget('SESSION_INVALID');
      throw new CustomerApiError(code, response.status, Number.isInteger(retry) && retry > 0 && retry <= 86400 ? retry : undefined);
    }
    return { value, response };
  }
  async function csrf(): Promise<string> {
    const { value } = await request('customer-auth/csrf');
    if (!record(value) || !exact(value, ['challenge']) || !text(value.challenge, 512)) malformed(); return value.challenge;
  }
  function readAccess(value: unknown): Access {
    if (!record(value) || !exact(value, ['accessToken', 'expiresAt', 'accountId']) || !text(value.accessToken, 8192) || typeof value.accountId !== 'string' || !uuid.test(value.accountId) || typeof value.expiresAt !== 'string' || !Number.isFinite(Date.parse(value.expiresAt)) || Date.parse(value.expiresAt) <= ports.now() || Date.parse(value.expiresAt) > ports.now() + 901000) malformed();
    return value as Access;
  }
  async function subject(): Promise<Subject> {
    if (!access) throw new CustomerApiError('SESSION_INVALID');
    const expected = access.accountId, current = generation;
    const { value } = await request('customer-auth/me', 'GET', undefined, { Authorization: 'Bearer ' + access.accessToken });
    if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
    if (!record(value) || !exact(value, ['accountId', 'displayName', 'verifiedEmail', 'securityVersion']) || value.accountId !== expected || !characters(value.displayName, 160) || !text(value.verifiedEmail, 254) || !version(value.securityVersion)) malformed(); return value as Subject;
  }
  async function refreshLocked(): Promise<void> {
    try {
      const challenge = await csrf(), result = await request('customer-auth/refresh', 'POST', undefined, { 'X-CSRF-Token': challenge });
      access = readAccess(result.value); generation++; const user = await subject(); publish({ status: 'authenticated', subject: user, error: null });
    } catch (error) { forget(error instanceof CustomerApiError ? error.code : 'SESSION_INVALID'); throw error; }
  }
  async function ensureAccess(): Promise<void> { if (!access) throw new CustomerApiError('SESSION_INVALID'); if (Date.parse(access.expiresAt) <= ports.now() + 30000) await refreshLocked(); }
  async function logoutLocked(): Promise<void> {
    const challenge = await csrf(); await request('customer-auth/logout', 'POST', undefined, { 'X-CSRF-Token': challenge }); forget(); channel?.postMessage('changed');
  }
  async function preauth(route: string, input: object, key: string, noContent: boolean): Promise<string | undefined> {
    if (!uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED');
    return ports.lock(async () => {
      if (access) throw new CustomerApiError('CUSTOMER_ALREADY_SIGNED_IN');
      const body = JSON.stringify(input);
      if (pending?.key === key && (pending.route !== route || pending.body !== body)) throw new CustomerApiError('IDEMPOTENCY_CONFLICT');
      const challenge = pending?.key === key ? pending.challenge : await csrf(); pending = { key, route, body, challenge };
      const { value, response } = await request('customer-auth/' + route, 'POST', body, { 'X-CSRF-Token': challenge, 'Idempotency-Key': key });
      if (noContent ? response.status !== 204 : response.status !== 202 || !record(value) || !exact(value, ['accepted', 'requestId']) || value.accepted !== true || typeof value.requestId !== 'string' || !uuid.test(value.requestId)) throw unknown();
      pending = undefined;
      return !noContent && record(value) ? value.requestId as string : undefined;
    });
  }
  function profile(value: unknown, response: Response): VersionedProfile {
    if (!record(value) || !exact(value, ['id', 'accountId', 'displayName', 'preferredLanguage', 'version'], ['businessContactEmail', 'businessContactPhone']) || typeof value.id !== 'string' || !uuid.test(value.id) || value.accountId !== access?.accountId || !version(value.version) || !characters(value.displayName, 160) || !['vi', 'en'].includes(value.preferredLanguage as string) || ('businessContactEmail' in value && !text(value.businessContactEmail, 254)) || ('businessContactPhone' in value && !characters(value.businessContactPhone, 32))) malformed();
    const etag = response.headers.get('ETag'); if (etag !== '"v' + value.version + '"') malformed(); return { profile: value as CustomerProfile, etag };
  }
  function draft(value: unknown): value is ApplicationDraft {
    if (!record(value) || !exact(value, [], ['entityType', 'jurisdiction', 'registeredName', 'legalIdentifier', 'registeredAddress', 'operatingAddress', 'representativeName', 'representativeEmail', 'representativeRelationship', 'businessContactAttestationId', 'evidenceIds', 'declarations'])) return false;
    if ('entityType' in value && !['COMPANY', 'HOUSEHOLD_BUSINESS'].includes(value.entityType as string)) return false;
    for (const [name, max] of Object.entries({ jurisdiction: 64, registeredName: 240, legalIdentifier: 80, representativeName: 160, representativeEmail: 254, representativeRelationship: 160 })) if (name in value && !characters(value[name], max)) return false;
    for (const name of ['registeredAddress', 'operatingAddress']) if (name in value) {
      const a = value[name]; if (!record(a) || !exact(a, ['country', 'administrativeArea', 'locality', 'addressLine']) || typeof a.country !== 'string' || !/^[A-Z]{2}$/.test(a.country) || !characters(a.administrativeArea, 160) || !characters(a.locality, 160) || !characters(a.addressLine, 500)) return false;
    }
    if ('businessContactAttestationId' in value && (typeof value.businessContactAttestationId !== 'string' || !uuid.test(value.businessContactAttestationId))) return false;
    if ('evidenceIds' in value && (!Array.isArray(value.evidenceIds) || value.evidenceIds.length > 5 || new Set(value.evidenceIds).size !== value.evidenceIds.length || value.evidenceIds.some(id => typeof id !== 'string' || !uuid.test(id)))) return false;
    if ('declarations' in value) { const d = value.declarations; if (!record(d) || !exact(d, ['accuracy', 'representation', 'consentVersion']) || d.accuracy !== true || d.representation !== true || !characters(d.consentVersion, 64)) return false; }
    return true;
  }
  function application(value: unknown): MerchantApplication {
    if (!record(value) || !exact(value, ['id', 'applicantAccountId', 'state', 'revision', 'version'], ['draft', 'submission', 'reviewRegionId', 'informationRequest', 'organizationId']) || typeof value.id !== 'string' || !uuid.test(value.id) || value.applicantAccountId !== access?.accountId || !version(value.revision) || !version(value.version) || !['DRAFT', 'SUBMITTED', 'UNDER_REVIEW', 'NEEDS_INFORMATION', 'APPROVED', 'REJECTED', 'WITHDRAWN'].includes(value.state as string)) malformed();
    for (const name of ['draft', 'submission']) if (name in value && !draft(value[name])) malformed();
    if ('reviewRegionId' in value && (typeof value.reviewRegionId !== 'string' || !uuid.test(value.reviewRegionId))) malformed();
    if ('informationRequest' in value && !characters(value.informationRequest, 1000)) malformed();
    if ('organizationId' in value && (value.state !== 'APPROVED' || typeof value.organizationId !== 'string' || !uuid.test(value.organizationId))) malformed();
    return value as MerchantApplication;
  }
  async function applicationWrite(path: string, method: 'POST' | 'PUT', input: ApplicationDraft, key: string, etag?: string): Promise<VersionedApplication> {
    if (!uuid.test(key) || !draft(input) || method === 'PUT' && !/^"v[1-9][0-9]*"$/.test(etag ?? '')) throw new CustomerApiError('VALIDATION_FAILED');
    await ensureAccess(); const current = generation, challenge = await csrf();
    const result = await request(path, method, JSON.stringify(input), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key, ...(etag ? { 'If-Match': etag } : {}) });
    if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
    try { const value = application(result.value); if (result.response.status !== (method === 'POST' ? 201 : 200) || result.response.headers.get('ETag') !== '"v' + value.version + '"') malformed(); return { application: value, etag: '"v' + value.version + '"' }; } catch { throw unknown(); }
  }
  function personalAddress(value: unknown): PersonalAddress {
    if (!record(value) || !exact(value, ['id', 'accountId', 'kind', 'contactName', 'contactPhone', 'address', 'isDefault', 'verificationStatus', 'version', 'createdAt', 'updatedAt'], ['label']) || typeof value.id !== 'string' || !uuid.test(value.id) || value.accountId !== access?.accountId || !version(value.version) || !['SENDER', 'RECIPIENT'].includes(value.kind as string) || !characters(value.contactName, 160) || typeof value.contactPhone !== 'string' || !/^\+84[35789]\d{8}$/.test(value.contactPhone) || 'label' in value && !characters(value.label, 80) || typeof value.isDefault !== 'boolean' || value.verificationStatus !== 'UNVERIFIED') malformed();
    const a = value.address;
    if (!record(a) || !exact(a, ['country', 'administrativeArea', 'locality', 'addressLine']) || a.country !== 'VN' || !characters(a.administrativeArea, 160) || !characters(a.locality, 160) || !characters(a.addressLine, 500)) malformed();
    if (typeof value.createdAt !== 'string' || !Number.isFinite(Date.parse(value.createdAt)) || typeof value.updatedAt !== 'string' || !Number.isFinite(Date.parse(value.updatedAt)) || Date.parse(value.updatedAt) < Date.parse(value.createdAt)) malformed();
    return value as PersonalAddress;
  }
  function shippingInput(value: unknown): value is ShippingDraftInput {
    if (!record(value) || !exact(value, ['sender', 'recipient', 'parcels'], ['reference', 'instructions'])) return false;
    if (value.reference != null && !characters(value.reference, 80) || value.instructions != null && !characters(value.instructions, 1000)) return false;
    for (const k of ['sender', 'recipient']) { const c = value[k]; if (!record(c) || !exact(c, ['name', 'phone', 'address']) || !characters(c.name, 160) || typeof c.phone !== 'string' || !/^\+84[35789][0-9]{8}$/.test(c.phone) || !record(c.address) || !exact(c.address, ['country', 'administrativeArea', 'locality', 'addressLine']) || c.address.country !== 'VN' || !characters(c.address.administrativeArea, 160) || !characters(c.address.locality, 160) || !characters(c.address.addressLine, 500)) return false; }
    return Array.isArray(value.parcels) && value.parcels.length >= 1 && value.parcels.length <= 5 && value.parcels.every(p => record(p) && exact(p, ['description', 'quantity', 'weightGrams', 'lengthMm', 'widthMm', 'heightMm', 'declaredValueVnd']) && characters(p.description, 160) && ['quantity', 'weightGrams', 'lengthMm', 'widthMm', 'heightMm', 'declaredValueVnd'].every(k => Number.isSafeInteger(p[k]) && (p[k] as number) >= (k === 'declaredValueVnd' ? 0 : 1) && (p[k] as number) <= (k === 'declaredValueVnd' ? 1e12 : k === 'weightGrams' ? 1e9 : 1e6)));
  }
  function shippingDraft(value: unknown): ShippingDraft {
    if (!record(value) || !exact(value, ['id', 'accountId', 'ownerType', 'state', 'input', 'version', 'createdAt', 'updatedAt']) || typeof value.id !== 'string' || !uuid.test(value.id) || value.accountId !== state.subject?.accountId || value.ownerType !== 'PERSONAL' || value.state !== 'DRAFT' || !version(value.version) || !shippingInput(value.input) || typeof value.createdAt !== 'string' || typeof value.updatedAt !== 'string' || !Number.isFinite(Date.parse(value.createdAt)) || !Number.isFinite(Date.parse(value.updatedAt)) || Date.parse(value.updatedAt) < Date.parse(value.createdAt)) malformed();
    return value as ShippingDraft;
  }
  function businessPreparation(value: unknown, context: BusinessContext, response?: Response): BusinessPreparation {
    if (!record(value) || !exact(value, ['id', 'organizationId', 'facilityId', 'creatorAccountId', 'state', 'preparationState', 'version', 'input', 'sourceChannel', 'sourceOrderReference', 'createdAt', 'updatedAt', 'allowedActions']) || value.organizationId !== context.organizationId || typeof value.id !== 'string' || !uuid.test(value.id) || typeof value.creatorAccountId !== 'string' || !uuid.test(value.creatorAccountId) || value.facilityId !== null && (typeof value.facilityId !== 'string' || !uuid.test(value.facilityId)) || !['DRAFT', 'ARCHIVED', 'BOOKED'].includes(String(value.state)) || value.preparationState !== 'DRAFT' || !version(value.version) || !shippingInput(value.input) || (value.sourceChannel === null) !== (value.sourceOrderReference === null) || value.sourceChannel !== null && (!characters(value.sourceChannel, 40) || !characters(value.sourceOrderReference, 80)) || typeof value.createdAt !== 'string' || typeof value.updatedAt !== 'string' || !Number.isFinite(Date.parse(value.createdAt)) || !Number.isFinite(Date.parse(value.updatedAt)) || Date.parse(value.updatedAt) < Date.parse(value.createdAt) || !Array.isArray(value.allowedActions) || new Set(value.allowedActions).size !== value.allowedActions.length || value.allowedActions.some(v => !['UPDATE', 'ARCHIVE'].includes(v)) || value.state !== 'DRAFT' && value.allowedActions.length !== 0) malformed();
    if (response && response.headers.get('ETag') !== '"v' + value.version + '"') malformed();
    return value as BusinessPreparation;
  }
  async function businessPreparationRequest(context: BusinessContext, suffix: string, method = 'GET', input?: unknown, key?: string, expected?: number, prefix: 'v' | 'a' | 'd' | 'n' = 'v', accept?: 'application/vnd.argopost.business-management.v2+json') {
    if (!uuid.test(context.organizationId) || key !== undefined && !uuid.test(key) || expected !== undefined && (prefix !== 'v' || /^facilities\/[a-f0-9-]+\/responsibilities$/.test(suffix) ? !Number.isSafeInteger(expected) || expected < 0 : !version(expected))) throw new CustomerApiError('VALIDATION_FAILED');
    await ensureAccess(); const current = generation, challenge = method === 'GET' ? undefined : await csrf();
    const result = await request('merchant-organizations/' + context.organizationId + '/' + suffix, method, input === undefined ? undefined : JSON.stringify(input), { Authorization: 'Bearer ' + access!.accessToken, ...(accept ? { Accept: accept } : {}), ...(challenge ? { 'X-CSRF-Token': challenge } : {}), ...(key ? { 'Idempotency-Key': key } : {}), ...(expected !== undefined ? { 'If-Match': '"' + prefix + expected + '"' } : {}) }, 4 * 1024 * 1024);
    if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
    if (result.response.headers.get('Cache-Control') !== 'no-store') { if (method !== 'GET') throw unknown(); malformed(); }
    return result;
  }
  function importJob(value: unknown, context: BusinessContext, response?: Response): BusinessImportJob {
    if (!record(value) || !exact(value, ['id', 'organizationId', 'facilityId', 'creatorAccountId', 'templateVersion', 'state', 'version', 'totalRows', 'validRows', 'invalidRows', 'createdRows', 'conflictRows', 'createdAt', 'updatedAt', 'rows', 'page', 'size', 'hasNext']) || value.organizationId !== context.organizationId || typeof value.id !== 'string' || !uuid.test(value.id) || typeof value.creatorAccountId !== 'string' || !uuid.test(value.creatorAccountId) || value.facilityId !== null && (typeof value.facilityId !== 'string' || !uuid.test(value.facilityId)) || value.templateVersion !== 'BUSINESS_CSV_V1' || !['PREVIEW', 'PARTIAL', 'COMPLETED'].includes(String(value.state)) || !version(value.version) || response && response.headers.get('ETag') !== '"v' + value.version + '"' || !['totalRows', 'validRows', 'invalidRows', 'createdRows', 'conflictRows', 'page'].every(k => Number.isSafeInteger(value[k]) && Number(value[k]) >= 0 && Number(value[k]) <= 100) || Number(value.totalRows) < 1 || Number(value.totalRows) !== Number(value.validRows) + Number(value.invalidRows) + Number(value.createdRows) + Number(value.conflictRows) || value.state === 'COMPLETED' && value.validRows !== 0 || value.state === 'PREVIEW' && (value.createdRows !== 0 || value.conflictRows !== 0) || typeof value.createdAt !== 'string' || typeof value.updatedAt !== 'string' || !Number.isFinite(Date.parse(value.createdAt)) || !Number.isFinite(Date.parse(value.updatedAt)) || Date.parse(value.updatedAt) < Date.parse(value.createdAt) || value.size !== 20 || !Array.isArray(value.rows) || value.rows.length !== Math.min(20, Math.max(0, Number(value.totalRows) - Number(value.page) * 20)) || value.hasNext !== (Number(value.totalRows) > (Number(value.page) + 1) * 20)) malformed();
    for (const [index, row] of value.rows.entries()) {
      if (!record(row) || !exact(row, ['rowNumber', 'state', 'input', 'errors', 'preparationId', 'version']) || row.rowNumber !== Number(value.page) * 20 + index + 1 || !['VALID', 'INVALID', 'CREATED', 'CONFLICT'].includes(String(row.state)) || !version(row.version) || !Array.isArray(row.errors) || row.errors.length > 40 || row.errors.some(e => !record(e) || !exact(e, ['rowNumber', 'field', 'code']) || e.rowNumber !== row.rowNumber || typeof e.field !== 'string' || !/^[a-z_]{1,40}$/.test(e.field) || typeof e.code !== 'string' || !/^[A-Z_]{1,64}$/.test(e.code)) || row.state === 'INVALID' && (row.input !== null || row.errors.length === 0) || ['VALID', 'CREATED'].includes(String(row.state)) && row.errors.length !== 0 || (row.state === 'CREATED') !== (typeof row.preparationId === 'string' && uuid.test(row.preparationId)) || row.state !== 'CREATED' && row.preparationId !== null) malformed();
      if (row.state !== 'INVALID') {
        if (!record(row.input) || !exact(row.input, ['facilityId', 'sourceChannel', 'sourceOrderReference', 'reference', 'instructions', 'sender', 'recipient', 'parcels']) || row.input.facilityId !== value.facilityId || !characters(row.input.sourceChannel, 40) || !characters(row.input.sourceOrderReference, 80) || !shippingInput({ reference: row.input.reference, instructions: row.input.instructions, sender: row.input.sender, recipient: row.input.recipient, parcels: row.input.parcels })) malformed();
      }
    }
    return value as BusinessImportJob;
  }
  async function draftWrite(path: string, method: 'POST' | 'PUT', input: ShippingDraftInput | undefined, key: string, etag?: string, archive = false): Promise<ShippingDraft | undefined> {
    if (!uuid.test(key) || etag !== undefined && !/^"v[1-9][0-9]*"$/.test(etag)) throw new CustomerApiError('VALIDATION_FAILED');
    await ensureAccess(); const current = generation, challenge = await csrf();
    const { value, response } = await request('customer/shipment-drafts' + path, method, input === undefined ? undefined : JSON.stringify(input), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key, ...(etag ? { 'If-Match': etag } : {}) });
    if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
    if (archive) { if (response.status !== 204) throw unknown(); return; }
    try { const result = shippingDraft(value); if (response.headers.get('ETag') !== '"v' + result.version + '"' || path && result.id !== path.slice(1)) malformed(); return result; } catch { throw unknown(); }
  }
  const date = (v: unknown): v is string => typeof v === 'string' && Number.isFinite(Date.parse(v));
  const money = (v: unknown): v is number => Number.isSafeInteger(v) && (v as number) > 0 && (v as number) <= 1e12;
  function validRoute(v: unknown, pickup: boolean) { return record(v) && exact(v, ['datasetVersion', 'originCode', 'destinationCode', 'classification', 'dropOffCode']) && text(v.datasetVersion, 64) && text(v.originCode, 32) && text(v.destinationCode, 32) && v.originCode !== v.destinationCode && (['INTRA', 'INTER'].includes(String(v.classification)) || v.classification === 'LOCAL' && !pickup && v.originCode === 'SIM-A1' && v.destinationCode === 'SIM-A3' && v.dropOffCode === 'SIM-DROP-A1') && (pickup ? v.dropOffCode === null : text(v.dropOffCode, 32)); }
  function validWindow(v: Record<string, unknown>) {
    if (!date(v.startsAt) || !date(v.endsAt) || !text(v.zoneId, 80)
        || !v.startsAt.endsWith('Z') || !v.endsAt.endsWith('Z')
        || Date.parse(v.startsAt) >= Date.parse(v.endsAt)) return false;
    try { new Intl.DateTimeFormat('vi-VN', { timeZone: v.zoneId }); return true; }
    catch { return false; }
  }
  function pickupPath(shipment: PilotShipment | BusinessShipmentView['shipment'], context?: BusinessContext) {
    if (!uuid.test(shipment.id) || shipment.quote.route.dropOffCode !== null
        || (context ? !('organizationId' in shipment) || shipment.organizationId !== context.organizationId
          : !('accountId' in shipment) || shipment.accountId !== state.subject?.accountId))
      throw new CustomerApiError('VALIDATION_FAILED');
    return 'shipments/' + shipment.id + '/pickup';
  }
  function pickupSummary(view: Record<string, unknown>): PickupSummary | undefined {
    if (!Object.hasOwn(view, 'pickup')) return undefined;
    const p = view.pickup;
    if (!record(p) || !exact(p, ['startsAt', 'endsAt', 'zoneId', 'surchargeVnd'])
        || !validWindow(p) || p.surchargeVnd !== 0) malformed();
    return p as PickupSummary;
  }
  function pickupPage(v: unknown, page: number): PickupPage {
    if (!record(v) || !exact(v, ['items', 'page', 'hasMore']) || v.page !== page
        || typeof v.hasMore !== 'boolean' || !Array.isArray(v.items) || v.items.length > 25) malformed();
    const ids = new Set<string>();
    for (const slot of v.items) {
      if (!record(slot) || !exact(slot, ['slotId', 'slotVersion', 'startsAt', 'endsAt', 'zoneId'])
          || typeof slot.slotId !== 'string' || !uuid.test(slot.slotId) || ids.has(slot.slotId)
          || !version(slot.slotVersion) || !validWindow(slot)) malformed();
      ids.add(slot.slotId);
    }
    return v as PickupPage;
  }
  function quoteBody(originCode: string, destinationCode: string, ordinaryGoodsConfirmed: boolean, slot?: PickupSlot, serviceCode?: ExtraService) {
    const facts = { originCode, destinationCode, ordinaryGoodsConfirmed };
    if (serviceCode && (!['ROAD_ECO', 'ROAD_EXPRESS'].includes(serviceCode)
        || (slot && (originCode !== 'SIM-A1' || destinationCode !== 'SIM-A2')))) throw new CustomerApiError('VALIDATION_FAILED');
    if (!slot) return serviceCode ? { ...facts, serviceCode } : facts;
    if (!uuid.test(slot.slotId) || !version(slot.slotVersion)) throw new CustomerApiError('VALIDATION_FAILED');
    return { ...facts, ...(serviceCode ? { serviceCode } : {}), pickup: { slotId: slot.slotId, slotVersion: slot.slotVersion } };
  }
  function pilotQuote(v: unknown, owner = state.subject?.accountId, pickup = false): PilotQuote {
    if (!record(v) || !exact(v, ['id', 'accountId', 'draftId', 'draftVersion', 'tariffVersion', 'route', 'parcels', 'feeLines', 'totalVnd', 'taxTreatment', 'createdAt', 'expiresAt', 'consumedBy']) || typeof v.id !== 'string' || !uuid.test(v.id) || v.accountId !== owner || typeof v.draftId !== 'string' || !uuid.test(v.draftId) || !version(v.draftVersion) || !text(v.tariffVersion, 64) || !validRoute(v.route, pickup) || !money(v.totalVnd) || v.taxTreatment !== 'SIMULATION_NOT_TAX_INVOICE' || !date(v.createdAt) || !date(v.expiresAt) || Date.parse(v.expiresAt) - Date.parse(v.createdAt) !== 900000 || v.consumedBy !== null && (typeof v.consumedBy !== 'string' || !uuid.test(v.consumedBy)) || !Array.isArray(v.parcels) || !v.parcels.length || v.parcels.length > 5 || !Array.isArray(v.feeLines) || v.feeLines.length !== v.parcels.length) malformed();
    quoteFacts(v, pickup);
    return v as PilotQuote;
  }
  function quoteFacts(v: Record<string, unknown>, pickup: boolean) {
    if (typeof v.id !== 'string' || !uuid.test(v.id) || !text(v.tariffVersion, 64) || !validRoute(v.route, pickup) || !money(v.totalVnd) || v.taxTreatment !== 'SIMULATION_NOT_TAX_INVOICE' || !date(v.createdAt) || !date(v.expiresAt) || Date.parse(v.expiresAt) - Date.parse(v.createdAt) !== 900000 || v.consumedBy !== null && (typeof v.consumedBy !== 'string' || !uuid.test(v.consumedBy)) || !Array.isArray(v.parcels) || !v.parcels.length || v.parcels.length > 5 || !Array.isArray(v.feeLines) || v.feeLines.length !== v.parcels.length) malformed();
    if (!v.parcels.every(p => record(p) && exact(p, ['weightGrams', 'lengthMm', 'widthMm', 'heightMm']) && Object.values(p).every(version)) || !v.feeLines.every((line, i) => record(line) && exact(line, ['parcelNumber', 'actualGrams', 'chargeableGrams', 'feeVnd']) && line.parcelNumber === i + 1 && line.actualGrams === (v.parcels as PilotQuote['parcels'])[i].weightGrams && version(line.chargeableGrams) && line.chargeableGrams % 500 === 0 && money(line.feeVnd)) || v.feeLines.reduce((sum, line) => sum + (line as { feeVnd: number }).feeVnd, 0) !== v.totalVnd) malformed();
  }
  function serviceFacts(v: Record<string, unknown>) {
    if ('roadOptionsEnabled' in v && (v.roadOptionsEnabled !== true || !v.pickupEnabled || !('dropOffOffers' in v))) malformed();
    if (!('dropOffOffers' in v)) return;
    if (!record(v.dropOffOffers) || !record(v.tariff) || !v.quoteEnabled) malformed();
    const versions = new Set([v.tariff.version]);
    for (const [service, card] of Object.entries(v.dropOffOffers)) {
      if (!['ROAD_ECO', 'ROAD_EXPRESS'].includes(service) || !record(card) || versions.has(card.version)) malformed();
      catalogFacts(v.coverage, card);
      versions.add(card.version);
    }
  }
  function catalogFacts(c: unknown, t: unknown) {
    if (!record(c) || t !== null && !record(t)) malformed();
    if (!exact(c, ['datasetVersion', 'namespace', 'provenance', 'effectiveFrom', 'areas', 'routes']) || !text(c.datasetVersion, 64) || !text(c.namespace, 64) || c.provenance !== 'SIMULATION' || !date(c.effectiveFrom) || !Array.isArray(c.areas) || c.areas.length > 100 || !c.areas.every(a => record(a) && exact(a, ['code', 'region', 'label', 'dropOffCode']) && Object.values(a).every(x => text(x, 160))) || !Array.isArray(c.routes) || c.routes.length > 100 || !c.routes.every(r => validRoute(r, false))) malformed();
    const fields = ['version', 'intraFirstVnd', 'intraStepVnd', 'interFirstVnd', 'interStepVnd', 'stepGrams', 'volumetricDivisor', 'maxParcels', 'maxActualGrams', 'maxDimensionMm', 'maxGirthMm', 'ttlSeconds', 'taxTreatment']; if (t !== null && (!exact(t, fields, ['local']) || ('local' in t && (!record(t.local) || !exact(t.local, ['firstVnd','stepVnd']) || !version(t.local.firstVnd) || !version(t.local.stepVnd))) || !text(t.version, 64) || t.taxTreatment !== 'SIMULATION_NOT_TAX_INVOICE' || !fields.filter(k => !['version', 'taxTreatment'].includes(k)).every(k => version(t[k])))) malformed();
  }
  function businessQuote(v: unknown, context: BusinessContext, pickup: boolean): BusinessQuote {
    if (!record(v) || !exact(v, ['id', 'organizationId', 'facilityId', 'creatorAccountId', 'preparationId', 'preparationVersion', 'contractId', 'contractVersion', 'tariffVersion', 'route', 'parcels', 'feeLines', 'totalVnd', 'taxTreatment', 'createdAt', 'expiresAt', 'consumedBy']) || v.organizationId !== context.organizationId || !['creatorAccountId', 'preparationId', 'contractId'].every(k => typeof v[k] === 'string' && uuid.test(v[k])) || !version(v.preparationVersion) || !version(v.contractVersion) || v.facilityId !== null && (typeof v.facilityId !== 'string' || !uuid.test(v.facilityId))) malformed();
    quoteFacts(v, pickup); return v as BusinessQuote;
  }
  function businessQuoteView(v: unknown, context: BusinessContext): BusinessQuoteView {
    if (!record(v) || !exact(v, ['quote', 'usable', 'serverTime'], ['pickup','codAmountVnd']) || typeof v.usable !== 'boolean' || !date(v.serverTime)) malformed(); if ('codAmountVnd' in v && (!version(v.codAmountVnd) || v.codAmountVnd > 10_000_000)) malformed();
    const pickup = pickupSummary(v); const q = businessQuote(v.quote, context, !!pickup);
    if ('codAmountVnd' in v && q.creatorAccountId !== access?.accountId) malformed();
    if (v.usable && (q.consumedBy !== null || Date.parse(v.serverTime) < Date.parse(q.createdAt) || Date.parse(v.serverTime) >= Date.parse(q.expiresAt))) malformed(); return { quote: q, usable: v.usable, serverTime: v.serverTime, ...(pickup ? { pickup } : {}), ...(version(v.codAmountVnd) ? { codAmountVnd: v.codAmountVnd } : {}) };
  }
  function matchesBookedParcels(parcels: readonly unknown[], expected: readonly DraftParcel[]): boolean {
    const ids = new Set<string>();
    return parcels.length === expected.length && parcels.every((parcel, index) => {
      if (!record(parcel) || !exact(parcel, ['id', 'parcelNumber', 'facts']) || parcel.parcelNumber !== index + 1
          || typeof parcel.id !== 'string' || !uuid.test(parcel.id) || ids.has(parcel.id)) return false;
      ids.add(parcel.id);
      const { facts } = parcel;
      const original = expected[index];
      return record(facts) && exact(facts, Object.keys(original))
        && Object.entries(original).every(([field, value]) => facts[field] === value);
    });
  }
  function businessShipment(v: unknown, context: BusinessContext): BusinessShipmentView {
    if (!record(v) || !exact(v, ['simulation', 'shipment', 'obligation'], ['pickup','codAmountVnd'])
        || ('codAmountVnd' in v && (!version(v.codAmountVnd) || v.codAmountVnd > 10_000_000)) || v.simulation !== true || !record(v.shipment) || !record(v.obligation)) malformed(); const d = v.shipment, o = v.obligation;
    if (!exact(d, ['id', 'organizationId', 'facilityId', 'creatorAccountId', 'code', 'preparationId', 'preparationVersion', 'bookingState', 'carrierState', 'input', 'quote', 'totalVnd', 'createdAt', 'parcels']) || d.organizationId !== context.organizationId || !['id', 'creatorAccountId', 'preparationId'].every(k => typeof d[k] === 'string' && uuid.test(d[k])) || typeof d.code !== 'string' || d.code !== 'AP-SIM-' + String(d.id).replaceAll('-', '') || !version(d.preparationVersion) || d.bookingState !== 'CONFIRMED' || d.carrierState !== 'NOT_ACCEPTED' || !shippingInput(d.input) || !money(d.totalVnd) || !date(d.createdAt) || !Array.isArray(d.parcels)) malformed();
    const q = businessQuote(d.quote, context, !!pickupSummary(v)); if (q.consumedBy !== d.id || q.facilityId !== d.facilityId || q.creatorAccountId !== d.creatorAccountId || q.preparationId !== d.preparationId || q.preparationVersion !== d.preparationVersion || q.totalVnd !== d.totalVnd
      || !quoteMatchesParcels(q, d.input.parcels) || !matchesBookedParcels(d.parcels, d.input.parcels)) malformed();
    if (!exact(o, ['id', 'organizationId', 'facilityId', 'shipmentId', 'quoteId', 'amountVnd', 'currency', 'state', 'payer', 'method', 'policyVersion', 'createdAt']) || typeof o.id !== 'string' || !uuid.test(o.id) || o.organizationId !== context.organizationId || o.facilityId !== d.facilityId || o.shipmentId !== d.id || o.quoteId !== q.id || o.amountVnd !== q.totalVnd || o.currency !== 'VND' || o.state !== 'UNPAID' || o.payer !== 'SENDER' || o.method !== 'CASH_ON_HANDOVER' || o.policyVersion !== 'BR13-BUSINESS-LOCAL-01' || !date(o.createdAt)) malformed(); return v as BusinessShipmentView;
  }
  function quoteView(v: unknown): PilotQuoteView {
    if (!record(v) || !exact(v, ['quote', 'usable', 'serverTime'], ['pickup','codAmountVnd'])
        || typeof v.usable !== 'boolean' || !date(v.serverTime)
        || ('codAmountVnd' in v && (!version(v.codAmountVnd) || v.codAmountVnd > 5_000_000))) malformed();
    const pickup = pickupSummary(v);
    const q = pilotQuote(v.quote, state.subject?.accountId, !!pickup);
    if (v.usable && (q.consumedBy !== null || Date.parse(v.serverTime) < Date.parse(q.createdAt)
        || Date.parse(v.serverTime) >= Date.parse(q.expiresAt))) malformed();
    return { quote: q, usable: v.usable, serverTime: v.serverTime, ...(pickup ? { pickup } : {}),
      ...(version(v.codAmountVnd) ? { codAmountVnd: v.codAmountVnd } : {}) };
  }
  function shipmentSnapshot(d: unknown, owner = state.subject?.accountId, pickup = false): PilotShipment {
    if (!record(d) || typeof d.accountId !== "string" || !uuid.test(d.accountId)) malformed();
    if (!exact(d, ['id', 'accountId', 'code', 'draftId', 'draftVersion', 'bookingState', 'carrierState', 'input', 'quote', 'totalVnd', 'createdAt', 'parcels']) || typeof d.id !== 'string' || !uuid.test(d.id) || d.accountId !== owner || typeof d.code !== 'string' || d.code !== 'AP-SIM-' + d.id.replaceAll('-', '') || typeof d.draftId !== 'string' || !uuid.test(d.draftId) || !version(d.draftVersion) || d.bookingState !== 'CONFIRMED' || d.carrierState !== 'NOT_ACCEPTED' || !shippingInput(d.input) || !money(d.totalVnd) || !date(d.createdAt) || !Array.isArray(d.parcels)) malformed();
    const q = pilotQuote(d.quote, owner, pickup); if (q.consumedBy !== d.id || q.draftId !== d.draftId || q.draftVersion !== d.draftVersion || q.totalVnd !== d.totalVnd
      || !quoteMatchesParcels(q, d.input.parcels) || !matchesBookedParcels(d.parcels, d.input.parcels)) malformed();
    return d as PilotShipment;
  }
  function shipmentView(v: unknown): PilotShipmentView {
    if (!record(v) || !exact(v, ['shipment', 'obligation', 'simulation'], ['pickup','codAmountVnd'])
        || ('codAmountVnd' in v && (!version(v.codAmountVnd) || v.codAmountVnd > 5_000_000)) || v.simulation !== true || !record(v.shipment) || !record(v.obligation)) malformed(); const d = shipmentSnapshot(v.shipment, state.subject?.accountId, !!pickupSummary(v)), o = v.obligation, q = d.quote;
    if (!exact(o, ['id', 'accountId', 'shipmentId', 'quoteId', 'amountVnd', 'currency', 'state', 'payer', 'method', 'policyVersion', 'createdAt']) || typeof o.id !== 'string' || !uuid.test(o.id) || o.accountId !== d.accountId || o.shipmentId !== d.id || o.quoteId !== q.id || o.amountVnd !== q.totalVnd || o.currency !== 'VND' || o.state !== 'UNPAID' || o.payer !== 'SENDER' || o.method !== 'CASH_ON_HANDOVER' || o.policyVersion !== 'BR13-LOCAL-PILOT-01' || !date(o.createdAt)) malformed();
    return v as PilotShipmentView;
  }
  const stationCode = (v: unknown): v is string => typeof v === 'string' && /^[A-Z0-9][A-Z0-9-]{0,31}$/.test(v);
  function trackingReference(v: unknown): string {
    if (!record(v) || !exact(v, ['reference']) || typeof v.reference !== 'string' || !/^APT-[0-9a-f]{64}$/.test(v.reference)) malformed();
    return v.reference;
  }
  function isHandlingState(value: unknown): value is PilotHandling['state'] {
    return value === 'WAITING_FOR_HANDOVER' || value === 'AT_STATION';
  }
  function handlingValue(v: unknown, shipment: string): PilotHandling {
    if (!record(v) || !exact(v, ['shipmentId', 'state', 'version', 'parcels', 'events', 'labelAvailable', 'simulation']) || v.shipmentId !== shipment || v.simulation !== true || v.labelAvailable !== true || !isHandlingState(v.state) || v.version !== (v.state === 'AT_STATION' ? 1 : 0) || !Array.isArray(v.parcels) || !v.parcels.length || v.parcels.length > 5 || !Array.isArray(v.events) || v.events.length !== v.version) malformed();
    if (!v.parcels.every((p, i) => record(p) && exact(p, ['parcelId', 'parcelNumber', 'barcode', 'state']) && typeof p.parcelId === 'string' && uuid.test(p.parcelId) && p.parcelNumber === i + 1 && p.barcode === 'AP-P-' + p.parcelId.replaceAll('-', '') && p.state === (v.version === 1 ? 'AT_STATION' : 'NOT_ACCEPTED')) || new Set(v.parcels.map(p => (p as { parcelId: string }).parcelId)).size !== v.parcels.length || !v.events.every(e => record(e) && exact(e, ['id', 'type', 'stationCode', 'occurredAt', 'provenance']) && typeof e.id === 'string' && uuid.test(e.id) && e.type === 'CARRIER_ACCEPTED_AT_STATION' && stationCode(e.stationCode) && date(e.occurredAt) && e.provenance === 'SIMULATION')) malformed();
    return v as PilotHandling;
  }
  function scanValue(v: unknown, station: string): StationScan {
    if (!record(v) || !exact(v, ['id', 'shipmentId', 'parcelId', 'barcode', 'stationCode', 'scannedAt']) || !['id', 'shipmentId', 'parcelId'].every(k => typeof v[k] === 'string' && uuid.test(v[k] as string)) || v.barcode !== 'AP-P-' + (v.parcelId as string).replaceAll('-', '') || v.stationCode !== station || !date(v.scannedAt)) malformed(); return v as StationScan;
  }
  function stationView(v: unknown, station: string, shipment?: string): StationView {
    if (!record(v) || !exact(v, ['cargo', 'scans', 'paymentState', 'simulation', 'policyVersion']) || v.simulation !== true || v.paymentState !== 'UNPAID' || v.policyVersion !== 'BR13-LOCAL-INTAKE-01' || !record(v.cargo) || !exact(v.cargo, ['shipment', 'handling']) || !record(v.cargo.shipment) || typeof v.cargo.shipment.accountId !== 'string' || !uuid.test(v.cargo.shipment.accountId) || !Array.isArray(v.scans) || v.scans.length > 5) malformed();
    const d = shipmentSnapshot(v.cargo.shipment, v.cargo.shipment.accountId), h = handlingValue(v.cargo.handling, d.id), scans = v.scans.map(s => scanValue(s, station));
    if (shipment && d.id !== shipment || d.quote.route.dropOffCode !== station || d.parcels.length !== h.parcels.length || d.parcels.some((p, i) => p.id !== h.parcels[i].parcelId) || h.events.some(e => e.stationCode !== station) || scans.some(s => s.shipmentId !== d.id || !d.parcels.some(p => p.id === s.parcelId)) || new Set(scans.map(s => s.parcelId)).size !== scans.length) malformed();return v as StationView;
  }
  function carrierStationView(v: unknown, station: string, shipment?: string): CarrierStationView {
    if (!record(v) || !exact(v, ['cargo', 'scans', 'paymentState', 'simulation', 'policyVersion'], ['serviceCode', 'firstAttemptDue'])
        || 'firstAttemptDue' in v && (!v.serviceCode || !date(v.firstAttemptDue))
        || 'serviceCode' in v && v.serviceCode !== 'ROAD_ECO' && v.serviceCode !== 'ROAD_EXPRESS' || v.simulation !== true || v.paymentState !== 'UNPAID' || !record(v.cargo) || !Array.isArray(v.scans) || v.scans.length > 5) malformed();
    const c = v.cargo;
    if (!exact(c, ['shipmentId', 'shipmentCode', 'ownerType', 'accountId', 'organizationId', 'facilityId', 'quoteId', 'totalVnd', 'createdAt', 'input', 'route', 'parcels', 'handling']) || !applicationId(c.shipmentId) || !applicationId(c.quoteId) || c.shipmentCode !== 'AP-SIM-' + c.shipmentId.replaceAll('-', '') || !money(c.totalVnd) || !date(c.createdAt) || !shippingInput(c.input) || !record(c.route) || !validRoute(c.route, false) || c.route.dropOffCode !== station || !Array.isArray(c.parcels) || c.parcels.length !== c.input.parcels.length || shipment !== undefined && c.shipmentId !== shipment) malformed();
    if (c.ownerType === 'PERSONAL' ? !applicationId(c.accountId) || c.organizationId !== null || c.facilityId !== null || v.policyVersion !== 'BR13-LOCAL-INTAKE-01' : c.ownerType !== 'BUSINESS' || c.accountId !== null || !applicationId(c.organizationId) || c.facilityId !== null && !applicationId(c.facilityId) || v.policyVersion !== 'BR13-BUSINESS-INTAKE-01') malformed();
    const h = handlingValue(c.handling, c.shipmentId), scans = v.scans.map(s => scanValue(s, station));
    if (!c.parcels.every((p, i) => record(p) && exact(p, ['id', 'parcelNumber', 'facts']) && p.id === h.parcels[i]?.parcelId && p.parcelNumber === i + 1 && record(p.facts) && exact(p.facts, Object.keys((c.input as ShippingDraftInput).parcels[i])) && Object.entries((c.input as ShippingDraftInput).parcels[i]).every(([key, val]) => (p.facts as Record<string, unknown>)[key] === val)) || c.parcels.length !== h.parcels.length || h.events.some(e => e.stationCode !== station || Date.parse(e.occurredAt) < Date.parse(c.createdAt as string)) || scans.some(s => s.shipmentId !== c.shipmentId || !h.parcels.some(p => p.parcelId === s.parcelId) || Date.parse(s.scannedAt) < Date.parse(c.createdAt as string)) || new Set(scans.map(s => s.parcelId)).size !== scans.length || new Set(scans.map(s => s.id)).size !== scans.length) malformed();
    return v as CarrierStationView;
  }
  async function stationRequest(station: string | undefined, suffix: string, method = 'GET', input?: unknown, key?: string, etag?: string) {
    if (station !== undefined && !stationCode(station) || key !== undefined && !uuid.test(key) || etag !== undefined && !/^"i[01]"$/.test(etag)) throw new CustomerApiError('VALIDATION_FAILED');
    await ensureAccess(); const current = generation, challenge = method === 'GET' ? undefined : await csrf();
    const result = await request('station-operations/stations' + (station ? '/' + station : '') + suffix, method, input === undefined ? undefined : JSON.stringify(input), { Authorization: 'Bearer ' + access!.accessToken, ...(challenge ? { 'X-CSRF-Token': challenge } : {}), ...(key ? { 'Idempotency-Key': key } : {}), ...(etag ? { 'If-Match': etag } : {}) }, 131072);if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');return result;
  }
  async function privateLabel(shipment: string, station?: string, organization?: string, handover = false): Promise<Blob> {
    if (handover && !organization || !uuid.test(shipment) || station !== undefined && !stationCode(station) || organization !== undefined && (!uuid.test(organization) || station !== undefined)) throw new CustomerApiError('VALIDATION_FAILED');await ensureAccess();const current = generation;let r: Response;
    try { r = await ports.fetch('/api/v1/' + (organization ? 'merchant-organizations/' + organization : station ? 'station-operations/stations/' + station : 'customer') + (handover ? '/handover-preparations/' + shipment + '/document' : '/shipments/' + shipment + (organization ? '/labels' : '/labels.pdf')), { method: 'GET', headers: { Authorization: 'Bearer ' + access!.accessToken }, credentials: 'same-origin', mode: 'same-origin', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(30000) }); } catch { throw new CustomerApiError('NETWORK_UNAVAILABLE'); }
    if (!r.ok) { if (r.status === 401) forget('SESSION_INVALID');throw new CustomerApiError(r.status === 404 ? 'RESOURCE_NOT_FOUND' : 'REQUEST_REJECTED', r.status); }
    if (handover && r.headers.get('Cache-Control') !== 'no-store' || r.headers.get('Content-Type')?.split(';')[0] !== 'application/pdf' || !r.body) malformed();const reader = r.body.getReader(), chunks: Uint8Array<ArrayBuffer>[] = [];let length = 0;
    try { while (true) { const part = await reader.read();if (part.done) break;length += part.value.byteLength;if (length > 12 * 1024 * 1024) malformed();chunks.push(new Uint8Array(part.value)); } } finally { await reader.cancel(); }
    if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');const result = new Blob(chunks, { type: 'application/pdf' });if (await result.slice(0, 5).text() !== '%PDF-') malformed();return result;
  }
  async function pilotWrite(path: string, body: unknown, etag: string, key: string) {
    if (!uuid.test(key) || !/^"v[1-9][0-9]*"$/.test(etag)) throw new CustomerApiError('VALIDATION_FAILED'); await ensureAccess(); const current = generation, challenge = await csrf();
    const result = await request('customer/' + path, 'POST', JSON.stringify(body), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'If-Match': etag, 'Idempotency-Key': key }); if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); return result;
  }
  async function pilotRead(path: string, maximum = 65536, expected?: number) { await ensureAccess(); const current = generation; const r = await request('customer/' + path, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken, ...(expected ? { 'If-Match': '"v' + expected + '"' } : {}) }, maximum); if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); return r; }
  function noticeScope(context?: BusinessContext): NoticeScope {
    if (!state.subject) throw new CustomerApiError('SESSION_CHANGED');
    return { ownerKind: context ? 'BUSINESS' : 'PERSONAL', accountId: state.subject.accountId, organizationId: context?.organizationId ?? null };
  }
  async function shipmentNoticeRequest(context: BusinessContext | undefined, suffix: string, method = 'GET') {
    if (context) return businessPreparationRequest(context, 'shipment-notices' + suffix, method);
    await ensureAccess(); const identity = generation, challenge = method === 'GET' ? undefined : await csrf();
    const result = await request('customer/shipment-notices' + suffix, method, undefined, { Authorization: 'Bearer ' + access!.accessToken, ...(challenge ? { 'X-CSRF-Token': challenge } : {}) });
    if (identity !== generation) throw new CustomerApiError('SESSION_CHANGED');
    if (result.response.headers.get('Cache-Control') !== 'no-store') malformed(); return result;
  }
  function addressResponse(value: unknown, response: Response, id?: string): VersionedAddress {
    const address = personalAddress(value), etag = response.headers.get('ETag');
    if (etag !== '"v' + address.version + '"' || id !== undefined && address.id !== id) malformed();
    return { address, etag };
  }
  async function addressWrite(path: string, method: 'POST' | 'PUT', input: AddressInput | undefined, key: string, etag?: string, archive = false): Promise<VersionedAddress | undefined> {
    if (!uuid.test(key) || etag !== undefined && !/^"v[1-9][0-9]*"$/.test(etag)) throw new CustomerApiError('VALIDATION_FAILED');
    await ensureAccess(); const current = generation, challenge = await csrf();
    const { value, response } = await request(path, method, input === undefined ? undefined : JSON.stringify(input), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key, ...(etag ? { 'If-Match': etag } : {}) });
    if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
    try {
      if (archive) { if (response.status !== 204) malformed(); return undefined; }
      if (response.status !== (method === 'POST' ? 201 : 200)) malformed();
      return addressResponse(value, response, method === 'PUT' ? path.split('/').at(-1) : undefined);
    } catch { throw unknown(); }
  }
  async function supportRequest<T>(path: string, parse: (value: unknown) => T, method = 'GET', input?: unknown, key?: string, expectedVersion?: number, target?: string) {
    if (target !== undefined && !uuid.test(target) || key !== undefined && !uuid.test(key) || expectedVersion !== undefined && !version(expectedVersion)) throw new CustomerApiError('VALIDATION_FAILED');
    await ensureAccess(); const current = generation, challenge = method === 'GET' ? undefined : await csrf();
    const result = await request(path, method, input === undefined ? undefined : JSON.stringify(input), { Authorization: 'Bearer ' + access!.accessToken, ...(challenge ? { 'X-CSRF-Token': challenge } : {}), ...(key ? { 'Idempotency-Key': key } : {}), ...(expectedVersion ? { 'If-Match': '"v' + expectedVersion + '"' } : {}) }, 4 * 1024 * 1024);
    if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
    try { return parse(result.value); } catch { if (method !== 'GET') throw unknown(); return malformed(); }
  }
  async function organizationSupportRequest<T>(context: BusinessContext, suffix: string, parse: (v: unknown) => T, method = 'GET', input?: unknown, key?: string, expected?: number, prefix: 'v' | 'a' | 'n' = 'v', etag = false) {
    const r = await businessPreparationRequest(context, suffix, method, input, key, expected, prefix);
    try { const parsed = parse(r.value); if (etag && (!record(parsed) || r.response.headers.get('ETag') !== '"' + prefix + parsed.version + '"')) throw new Error(); return parsed; } catch { if (method !== 'GET') throw unknown(); return malformed(); }
  }
  async function claimFile(context: BusinessContext, metadata: ClaimEvidence, file?: File) {
    contactId(context.organizationId); contactId(metadata.intakeId); contactId(metadata.id); await ensureAccess(); const current = generation, challenge = file ? await csrf() : undefined;
    try { const result = await evidenceTransfer(ports.fetch, '/api/v1/merchant-organizations/' + context.organizationId + '/claim-intakes/' + metadata.intakeId + '/evidence/' + metadata.id, access!.accessToken, metadata, file, challenge); if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); return result; } catch (e) { if (e instanceof CustomerApiError && e.status === 401) forget('SESSION_INVALID'); throw e; }
  }
  const supportResource = (id: string) => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); return 'customer/support-tickets/' + id; };
  const caseResource = (id: string) => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); return 'support-operations/cases/' + id; };
  const supportBound = (value: unknown, id?: string, staff = false) => { const d = supportDetail(value, staff); if (id && d.ticket.id !== id) malformed(); return d; };
  return {
    claimEvidence: (c: BusinessContext, id: string) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'claim-intakes/' + id + '/evidence', v => claimEvidenceList(v, id)); }),
    reserveClaimEvidence: (c: BusinessContext, id: string, input: { mime: string; bytes: number; sha256: string }, version: number, key: string) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'claim-intakes/' + id + '/evidence-reservations', v => claimEvidence(v, id), 'POST', input, key, version); }),
    uploadClaimEvidence: (c: BusinessContext, metadata: ClaimEvidence, file: File) => ports.lock(async () => { const result = await claimFile(c, metadata, file); if (result instanceof Blob) throw unknown(); return result; }),
    downloadClaimEvidence: (c: BusinessContext, metadata: ClaimEvidence) => ports.lock(async () => { const result = await claimFile(c, metadata); if (!(result instanceof Blob)) malformed(); return result as Blob; }),
    organizationClaimIntakes: (c: BusinessContext, page = 0, state = '') => ports.lock(() => { if (!Number.isSafeInteger(page) || page < 0 || page > 100000 || state && !['RECEIVED', 'UNDER_REVIEW', 'NEEDS_INFORMATION', 'CLOSED_WITHOUT_DECISION'].includes(state)) throw new CustomerApiError('VALIDATION_FAILED'); return organizationSupportRequest(c, 'claim-intakes?' + new URLSearchParams({ page: String(page), ...(state ? { state } : {}) }), v => claimPage(v, c.organizationId, undefined, page)); }),
    claimIntakeReport: (c: BusinessContext) => ports.lock(() => organizationSupportRequest(c, 'claim-intake-reports', v => claimReport(v, c.organizationId))),
    claimIntakeNotices: (c: BusinessContext, page = 0) => ports.lock(() => { if (!Number.isSafeInteger(page) || page < 0 || page > 100000) throw new CustomerApiError('VALIDATION_FAILED'); return organizationSupportRequest(c, 'claim-intake-notices?page=' + page, v => claimNotices(v, page)); }),
    claimIntakes: (c: BusinessContext, ticket: string, page = 0) => ports.lock(() => { contactId(ticket); if (!Number.isSafeInteger(page) || page < 0 || page > 100000) throw new CustomerApiError('VALIDATION_FAILED'); return organizationSupportRequest(c, 'claim-intakes?ticketId=' + ticket + '&page=' + page, v => claimPage(v, c.organizationId, ticket, page)); }),
    claimIntake: (c: BusinessContext, id: string) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'claim-intakes/' + id, v => claimDetail(v, c.organizationId, id)); }),
    createClaimIntake: (c: BusinessContext, ticketId: string, category: string, narrative: string, key: string) => ports.lock(() => { contactId(ticketId); return organizationSupportRequest(c, 'claim-intakes', v => claimDetail(v, c.organizationId), 'POST', { ticketId, category, narrative }, key); }),
    supplementClaim: (c: BusinessContext, id: string, narrative: string, version: number, key: string) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'claim-intakes/' + id + '/supplements', v => claimDetail(v, c.organizationId, id), 'POST', { narrative }, key, version); }),
    claimIntakeReceipt: (c: BusinessContext, operation: 'CREATE' | 'SUPPLEMENT', key: string) => ports.lock(() => { contactId(key); if (!['CREATE', 'SUPPLEMENT'].includes(operation)) throw new CustomerApiError('VALIDATION_FAILED'); return organizationSupportRequest(c, 'claim-intake-receipts/' + operation + '/' + key, organizationSupportReceipt); }),
    organizationSupportQueue: (org: string, page = 0) => ports.lock(() => { contactId(org); return supportRequest('support-operations/organization-queue?organizationId=' + org + '&page=' + page + '&size=20', v => organizationTicketPage(v, org, page)); }),
    organizationSupportCase: (org: string, id: string) => ports.lock(() => { contactId(org); contactId(id); return supportRequest('support-operations/organization-cases/' + id, v => organizationTicketDetail(v, org, id, true)); }),
    assignOrganizationSupportCase: (org: string, id: string, assigneeAccountId: string, version: number, key: string) => ports.lock(() => { contactId(org); contactId(id); contactId(assigneeAccountId); return supportRequest('support-operations/organization-cases/' + id + '/assignments', v => { const s = organizationTicket(v, org); if (s.id !== id) malformed(); return s; }, 'POST', { assigneeAccountId }, key, version, id); }),
    commandOrganizationSupportCase: (org: string, id: string, action: string, message: string, version: number, key: string) => ports.lock(() => { contactId(org); contactId(id); if (!['START', 'REPLY', 'REQUEST_INFORMATION', 'RESOLVE', 'REOPEN'].includes(action)) throw new CustomerApiError('VALIDATION_FAILED'); return supportRequest('support-operations/organization-cases/' + id + (action === 'REPLY' ? '/replies' : '/transitions'), v => organizationTicketDetail(v, org, id, true), 'POST', action === 'REPLY' ? { message } : { action, message }, key, version, id); }),
    organizationCarrierSupportReceipt: (op: 'CARRIER_ASSIGN' | 'CARRIER_REPLY' | 'CARRIER_TRANSITION', key: string) => ports.lock(() => { contactId(key); if (!['CARRIER_ASSIGN', 'CARRIER_REPLY', 'CARRIER_TRANSITION'].includes(op)) throw new CustomerApiError('VALIDATION_FAILED'); return supportRequest('support-operations/organization-receipts/' + op + '/' + key, organizationSupportReceipt); }),
    listOrganizationTickets: (c: BusinessContext, q: OrganizationTicketQuery, search = '') => ports.lock(async () => {
      const p = new URLSearchParams(); for (const [k, v] of Object.entries(q)) if (v !== undefined) p.set(k, String(v));
      return search.trim() ? organizationSupportRequest(c, 'support-tickets/search', v => organizationTicketPage(v, c.organizationId, q.page), 'POST', { ...q, search }) : organizationSupportRequest(c, 'support-tickets?' + p, v => organizationTicketPage(v, c.organizationId, q.page));
    }),
    readOrganizationTicket: (c: BusinessContext, id: string) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'support-tickets/' + id, v => organizationTicketDetail(v, c.organizationId, id), 'GET', undefined, undefined, undefined, 'v', true); }),
    createOrganizationTicket: (c: BusinessContext, input: OrganizationTicketCreate, key: string) => ports.lock(() => organizationSupportRequest(c, 'support-tickets', v => organizationTicketDetail(v, c.organizationId), 'POST', input, key, undefined, 'v', true)),
    commandOrganizationTicket: (c: BusinessContext, id: string, op: 'REPLY' | 'REQUEST_REVIEW' | 'ACKNOWLEDGE', message: string, version: number, key: string) => ports.lock(() => {
      contactId(id); const suffix = { REPLY: 'replies', REQUEST_REVIEW: 'review-requests', ACKNOWLEDGE: 'acknowledgements' }[op]; if (!suffix) throw new CustomerApiError('VALIDATION_FAILED');
      return organizationSupportRequest(c, 'support-tickets/' + id + '/' + suffix, v => organizationTicketDetail(v, c.organizationId, id), 'POST', op === 'ACKNOWLEDGE' ? {} : { message }, key, version, 'v', true);
    }),
    organizationSupportReceipt: (c: BusinessContext, op: OrganizationTicketOperation, key: string) => ports.lock(() => { contactId(key); if (!['CREATE', 'REPLY', 'REQUEST_REVIEW', 'ACKNOWLEDGE', 'ASSIGN', 'PREFERENCES', 'READ_NOTICE'].includes(op)) throw new CustomerApiError('VALIDATION_FAILED'); return organizationSupportRequest(c, 'support-receipts/' + op + '/' + key, organizationSupportReceipt); }),
    readOrganizationSupportAssignment: (c: BusinessContext, id: string) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'support-tickets/' + id + '/assignment', v => organizationTicketAssignment(v, c.organizationId, id), 'GET', undefined, undefined, undefined, 'a', true); }),
    organizationSupportCandidates: (c: BusinessContext, id: string, page = 0) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'support-tickets/' + id + '/assignment-candidates?page=' + page + '&size=20', v => organizationSupportMembers(v, page)); }),
    assignOrganizationSupport: (c: BusinessContext, id: string, assignee: string | null, version: number, key: string) => ports.lock(() => { contactId(id); if (assignee) contactId(assignee); return organizationSupportRequest(c, 'support-tickets/' + id + '/assignment', v => organizationTicketAssignment(v, c.organizationId, id), 'PUT', { assigneeAccountId: assignee }, key, version, 'a', true); }),
    organizationSupportHistory: (c: BusinessContext, id: string, page = 0) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'support-tickets/' + id + '/internal-history?page=' + page + '&size=20', v => organizationSupportHistory(v, page)); }),
    organizationSupportReport: (c: BusinessContext, q: URLSearchParams) => ports.lock(() => organizationSupportRequest(c, 'support-reports?' + q, v => organizationSupportReport(v, c.organizationId))),
    organizationSupportPreferences: (c: BusinessContext) => ports.lock(() => organizationSupportRequest(c, 'support-notification-preferences', organizationSupportPreferences, 'GET', undefined, undefined, undefined, 'n', true)),
    saveOrganizationSupportPreferences: (c: BusinessContext, enabled: boolean, eventTypes: string[], version: number, key: string) => ports.lock(() => organizationSupportRequest(c, 'support-notification-preferences', organizationSupportPreferences, 'PUT', { enabled, eventTypes }, key, version, 'n', true)),
    organizationSupportNotices: (c: BusinessContext, page = 0) => ports.lock(() => organizationSupportRequest(c, 'support-notices?page=' + page + '&size=20', v => organizationSupportNotices(v, c.organizationId, page))),
    readOrganizationSupportNotice: (c: BusinessContext, id: string, version: number, key: string) => ports.lock(() => { contactId(id); return organizationSupportRequest(c, 'support-notices/' + id + '/read', v => organizationSupportNotice(v, c.organizationId), 'POST', {}, key, version, 'v', true); }),
    listSupportTickets: (page = 0, state = '', category = '', shipmentId = '') => ports.lock(async () => { if (!Number.isSafeInteger(page) || page < 0 || shipmentId && !uuid.test(shipmentId)) throw new CustomerApiError('VALIDATION_FAILED'); const p = new URLSearchParams({ page: String(page), size: '20', ...(state ? { state } : {}), ...(category ? { category } : {}), ...(shipmentId ? { shipmentId } : {}) }); return supportRequest('customer/support-tickets?' + p, v => supportPage(v, page)); }),
    readSupportTicket: (id: string) => ports.lock(() => supportRequest(supportResource(id), v => supportBound(v, id))),
    createSupportTicket: (input: SupportCreate, key: string) => ports.lock(() => supportRequest('customer/support-tickets', v => { const d = supportBound(v); if (d.ticket.kind !== input.kind || d.ticket.shipmentId !== (input.shipmentId ?? null) || d.ticket.category !== input.category || d.ticket.subject !== input.subject.trim()) malformed(); return d; }, 'POST', input, key)),
    commandSupportTicket: (id: string, operation: Exclude<SupportOperation, 'CREATE'>, message: string, expectedVersion: number, key: string) => ports.lock(() => { const suffix = { REPLY: 'replies', REQUEST_REVIEW: 'review-requests', ACKNOWLEDGE: 'acknowledgements' }[operation]; if (!suffix) throw new CustomerApiError('VALIDATION_FAILED'); return supportRequest(supportResource(id) + '/' + suffix, v => supportBound(v, id), 'POST', operation === 'ACKNOWLEDGE' ? undefined : { message }, key, expectedVersion, id); }),
    readSupportReceipt: (operation: SupportOperation, key: string) => ports.lock(() => { if (!uuid.test(key) || !['CREATE', 'REPLY', 'REQUEST_REVIEW', 'ACKNOWLEDGE'].includes(operation)) throw new CustomerApiError('VALIDATION_FAILED'); return supportRequest('customer/support-receipts/' + operation + '/' + key, v => supportReceipt(v, operation)); }),
    readSupportQueue: (page = 0) => ports.lock(() => { if (!Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED'); return supportRequest('support-operations/queue?page=' + page + '&size=20', v => supportPage(v, page)); }),
    readSupportCase: (id: string) => ports.lock(() => supportRequest(caseResource(id), v => supportBound(v, id, true))),
    assignSupportCase: (id: string, assigneeAccountId: string, expectedVersion: number, key: string) => ports.lock(() => { if (!uuid.test(assigneeAccountId)) throw new CustomerApiError('VALIDATION_FAILED'); return supportRequest(caseResource(id) + '/assignments', v => { const summary = supportSummary(v); if (summary.id !== id) malformed(); return summary; }, 'POST', { assigneeAccountId }, key, expectedVersion, id); }),
    transitionSupportCase: (id: string, action: string, message: string, expectedVersion: number, key: string) => ports.lock(() => { if (!['START', 'REQUEST_INFORMATION', 'RESOLVE', 'REOPEN'].includes(action)) throw new CustomerApiError('VALIDATION_FAILED'); return supportRequest(caseResource(id) + '/transitions', v => supportBound(v, id, true), 'POST', { action, message }, key, expectedVersion, id); }),
    readShippingReport: (parameters: URLSearchParams) => ports.lock(async () => { const { value } = await pilotRead('personal-shipping-reports?' + parameters.toString(), 1024 * 1024); try { return parseShippingReport(value); } catch { return malformed(); } }),
    readAnalytics: (parameters: URLSearchParams) => ports.lock(async () => {
      const { value } = await pilotRead('personal-analytics?' + parameters.toString(), 1024 * 1024);
      try { return parseAnalytics(value); } catch { return malformed(); }
    }),
    getSnapshot: () => state,
    subscribe: (listener: () => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; },
    initialize(): Promise<void> {
      initialization ??= ports.lock(async () => {
        try { await refreshLocked(); } catch (error) {
          if (error instanceof CustomerApiError && error.status === 401) {
            // Explicitly clear the known invalid/replayed family, without retrying refresh.
            try { await logoutLocked(); } catch { forget('SESSION_INVALID'); }
          }
        }
      }).catch(error => { forget(error instanceof CustomerApiError ? error.code : 'SESSION_INVALID'); }); return initialization;
    },
    async login(email: string, password: string): Promise<void> {
      await ports.lock(async () => {
        try {
          const challenge = await csrf(), { value } = await request('customer-auth/login', 'POST', JSON.stringify({ email, password }), { 'X-CSRF-Token': challenge });
          access = readAccess(value); generation++; pending = undefined; const user = await subject(); publish({ status: 'authenticated', subject: user, error: null }); channel?.postMessage('changed');
        } catch (error) { forget(error instanceof CustomerApiError ? error.code : 'SESSION_INVALID'); throw error; }
      });
    },
    logout: () => ports.lock(async () => { try { await logoutLocked(); } catch (error) { forget(error instanceof CustomerApiError ? error.code : 'OUTCOME_UNKNOWN'); throw error; } }),
    discardPending() { pending = undefined; },
    async enroll(input: Enrollment, key: string): Promise<void> { const id = await preauth('enrollments', input, key, false); beginOtp('verification', id!, input.email, ports.now() + 120000); },
    async resend(email: string, key: string): Promise<void> { const id = await preauth('verification-resend', { email }, key, false); beginOtp('verification', id!, email, ports.now() + 120000); },
    async recover(email: string, key: string): Promise<void> { const id = await preauth('recovery', { email }, key, false); beginOtp('recovery', id!, email, ports.now() + 120000); },
    async verifyRecovery(code: string, key: string): Promise<void> {
      const locator = getOtpChallenge('recovery');
      if (!locator || !/^\d{6}$/.test(code) || !uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED');
      await ports.lock(async () => {
        if (access) throw new CustomerApiError('CUSTOMER_ALREADY_SIGNED_IN');
        const body = JSON.stringify({ proofId: locator.proofId, proof: code });
        if (pending?.key === key && (pending.route !== 'recovery-verifications' || pending.body !== body)) throw new CustomerApiError('IDEMPOTENCY_CONFLICT');
        const challenge = pending?.key === key ? pending.challenge : await csrf(); pending = { key, route: 'recovery-verifications', body, challenge };
        const { value, response } = await request('customer-auth/recovery-verifications', 'POST', body, { 'X-CSRF-Token': challenge, 'Idempotency-Key': key });
        if (response.status !== 200 || !record(value) || !exact(value, ['proofId', 'proof', 'expiresAt']) || value.proofId !== locator.proofId || typeof value.proof !== 'string' || !/^[A-Za-z0-9_-]{43}$/.test(value.proof) || typeof value.expiresAt !== 'string' || !Number.isFinite(Date.parse(value.expiresAt)) || Date.parse(value.expiresAt) <= ports.now() || Date.parse(value.expiresAt) > ports.now() + 121000) throw unknown();
        acceptRecoveryGrant({ proofId: locator.proofId, proof: value.proof }); pending = undefined;
      });
    },
    async verify(key: string, code?: string): Promise<void> {
      const locator = getVerificationLocator();
      if (locator) {
        if (!code || !/^\d{6}$/.test(code)) throw new CustomerApiError('VALIDATION_FAILED');
        await preauth('verifications', { proofId: locator.proofId, proof: code }, key, true);
      } else await withEntryProof('verification', proof => preauth('verifications', proof, key, true));
      clearEntryProof();
    },
    async confirmRecovery(newPassword: string, key: string): Promise<void> { await withEntryProof('recovery', proof => preauth('recovery-confirm', { ...proof, newPassword }, key, true)); clearEntryProof(); },
    readStatement: (context: BusinessContext | null, selector: { businessDate: string } | { settlementId: string } | { shipment: string } | { page: number }) => ports.lock(async () => {
      const list = 'businessDate' in selector, shipment = 'shipment' in selector, history = 'page' in selector;
      if (context !== null && (context.statementRead !== true || !uuid.test(context.organizationId)
        || (shipment || history) && (!context.permissions.includes('shipment.draft.read') || !context.permissions.includes('shipment.finance.read')))) {
        throw new CustomerApiError('RESOURCE_NOT_FOUND', 404);
      }
      if (Object.keys(selector).length !== 1 || (list ? !/^\d{4}-\d{2}-\d{2}$/.test(selector.businessDate)
        : history ? !Number.isInteger(selector.page) || selector.page < 0 || selector.page > 999999
        : !uuid.test(shipment ? selector.shipment : selector.settlementId))) throw new CustomerApiError('VALIDATION_FAILED');
      const subject = state.subject;
      await ensureAccess();
      if (!subject || subject.accountId !== access?.accountId || subject.securityVersion !== state.subject?.securityVersion)
        throw new CustomerApiError('SESSION_CHANGED');
      const current = generation, challenge = await csrf();
      if (current !== generation || !access) throw new CustomerApiError('SESSION_CHANGED');
      const prefix = context === null ? 'customer' : 'customer/organizations/' + context.organizationId;
      const path = prefix + '/cod-statements/' + (list ? 'list' : shipment ? 'shipment' : history ? 'history' : 'detail');
      const body = list ? { businessDate: selector.businessDate } : shipment ? { shipment: selector.shipment }
        : history ? { page: String(selector.page) } : { settlementId: selector.settlementId };
      const result = await request(path, 'POST', JSON.stringify(body), {
        Authorization: 'Bearer ' + access.accessToken, 'X-CSRF-Token': challenge,
      }, 4 * 1024 * 1024);
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (result.response.headers.get('Cache-Control') !== 'no-store') malformed();
      return result.value;
    }),
    businessContexts: () => ports.lock(async () => {
      await ensureAccess(); const current = generation;
      const { value, response } = await request('customer/business-contexts', 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (response.headers.get('Cache-Control') !== 'no-store') malformed(); return parseBusinessContexts(value);
    }),
    readTeamMembers: (context: BusinessContext, query: TeamQuery) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'team/members/search', 'POST', query); try { return teamMembers(r.value, query); } catch { return malformed(); } }),
    readTeamMember: (context: BusinessContext, id: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'team/members/' + id); try { const m = teamMember(r.value, id); if (r.response.headers.get('ETag') !== '\"v' + m.version + '\"') return malformed(); return m; } catch { return malformed(); } }),
    readTeamRoleTemplates: (context: BusinessContext) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'team/role-templates'); try { return teamRoleTemplates(r.value); } catch { return malformed(); } }),
    readTeamAudit: (context: BusinessContext, query: TeamAuditQuery) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'team/audit/search', 'POST', query); try { return teamAudits(r.value, query); } catch { return malformed(); } }),
    reauthenticateTeam: (password: string, key: string) => ports.lock(async () => {
      contactId(key); await ensureAccess(); const current = generation, challenge = await csrf(), email = state.subject?.verifiedEmail;
      if (!email) throw new CustomerApiError('SESSION_INVALID');
      const r = await request('customer-auth/reauthentication', 'POST', JSON.stringify({ email, password }), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      try { if (r.response.headers.get('Cache-Control') !== 'no-store' || !record(r.value) || !exact(r.value, ['proofId', 'expiresAt']) || typeof r.value.proofId !== 'string' || !uuid.test(r.value.proofId) || !date(r.value.expiresAt)) throw new Error(); return { proofId: r.value.proofId, expiresAt: r.value.expiresAt }; } catch { throw unknown(); }
    }),
    changeTeamMember: (context: BusinessContext, original: TeamMemberDetail, input: { operation: 'access' | 'suspend' | 'resume' | 'revoke'; role: 'MANAGER' | 'OPERATOR'; grants: TeamGrant[]; reason: string; reauthenticationProofId: string }, key: string) => ports.lock(async () => {
      contactId(original.membershipId); contactId(input.reauthenticationProofId);
      const access = input.operation === 'access', body = { reason: input.reason, reauthenticationProofId: input.reauthenticationProofId, ...(access ? { role: input.role, grants: input.grants } : {}) };
      const r = await businessPreparationRequest(context, 'team/members/' + original.membershipId + (access ? '/access' : '/' + input.operation), access ? 'PUT' : 'POST', body, key, original.version);
      try { const m = teamMember(r.value, original.membershipId); if (r.response.headers.get('ETag') !== '"v' + m.version + '"') throw new Error(); return m; } catch { throw unknown(); }
    }),
    readTeamInvitations: (context: BusinessContext, query: TeamInvitationQuery) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'team/invitations/search', 'POST', query); try { return teamInvitations(r.value, query); } catch { return malformed(); } }),
    inviteTeamMember: (context: BusinessContext, input: TeamInvitationInput, key: string) => ports.lock(async () => {
      const r = await businessPreparationRequest(context, 'team/invitations', 'POST', input, key);
      try { const i = teamInvitation(r.value); if (r.response.headers.get('ETag') !== '"v' + i.version + '"') throw new Error(); return i; } catch { throw unknown(); }
    }),
    changeTeamInvitation: (context: BusinessContext, original: TeamInvitation, operation: 'resend' | 'revoke', reason: string, key: string) => ports.lock(async () => {
      contactId(original.id); const r = await businessPreparationRequest(context, 'team/invitations/' + original.id + '/' + operation, 'POST', { reason }, key, original.version);
      try { const i = teamInvitation(r.value); if (i.id !== original.id || r.response.headers.get('ETag') !== '"v' + i.version + '"') throw new Error(); return i; } catch { throw unknown(); }
    }),
    decideTeamInvitation: (id: string, accept: boolean, key: string) => ports.lock(async () => {
      contactId(id); contactId(key); await ensureAccess(); const current = generation, challenge = await csrf();
      const result = await withTeamInvitation(id, proof => request('customer/organization-invitations/' + id + (accept ? '/accept' : '/decline'), 'POST', JSON.stringify({ proof }), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key }));
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (result.response.headers.get('Cache-Control') !== 'no-store') throw unknown();
      try { return teamDecision(result.value, id, accept); } catch { throw unknown(); }
    }),
    listMerchantPreparationWork: (context: BusinessContext, site: string, page = 0, state?: string) => ports.lock(async () => { contactId(site); const q = new URLSearchParams({ page: String(page), size: '20' }); if (state) q.set('preparationState', state); const r = await businessPreparationRequest(context, 'facilities/' + site + '/preparation-work?' + q); try { return parsePreparationPage(r.value, context.organizationId, site, page); } catch { return malformed(); } }),
    readMerchantPreparationWork: (context: BusinessContext, id: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'shipment-preparation-work/' + id); try { const p = parseParcelPreparation(r.value, context.organizationId); if (p.id !== id || r.response.headers.get('ETag') !== '\"v' + p.version + '\"') return malformed(); return p; } catch { return malformed(); } }),
    createMerchantPreparationWork: (context: BusinessContext, shipmentId: string, key: string) => ports.lock(async () => { contactId(shipmentId); const r = await businessPreparationRequest(context, 'shipment-preparation-work', 'POST', { shipmentId }, key); try { const p = parseParcelPreparation(r.value, context.organizationId); if (p.shipmentId !== shipmentId || r.response.headers.get('ETag') !== '\"v' + p.version + '\"') throw new Error(); return p; } catch { throw unknown(); } }),
    checkMerchantPreparation: (context: BusinessContext, original: ParcelPreparation, input: WorkCheck, key: string) => ports.lock(async () => { contactId(original.id); contactId(input.parcelId); const r = await businessPreparationRequest(context, 'shipment-preparation-work/' + original.id + '/checks', 'POST', { parcelId: input.parcelId, condition: input.result, note: input.note }, key, original.version); try { const p = parseParcelPreparation(r.value, context.organizationId, original.facilityId); if (p.id !== original.id || r.response.headers.get('ETag') !== '\"v' + p.version + '\"') throw new Error(); return p; } catch { throw unknown(); } }),
    transitionMerchantPreparation: (context: BusinessContext, original: ParcelPreparation, action: 'PACK' | 'READY' | 'REOPEN', reason: string | null, key: string) => ports.lock(async () => { contactId(original.id); const r = await businessPreparationRequest(context, 'shipment-preparation-work/' + original.id + '/transitions', 'POST', { action, reason }, key, original.version); try { const p = parseParcelPreparation(r.value, context.organizationId, original.facilityId); if (p.id !== original.id || r.response.headers.get('ETag') !== '\"v' + p.version + '\"') throw new Error(); return p; } catch { throw unknown(); } }),
    listMerchantHandovers: (context: BusinessContext, site: string, page = 0, state?: string) => ports.lock(async () => { contactId(site); const q = new URLSearchParams({ facilityId: site, page: String(page), size: '20' }); if (state) q.set('state', state); const r = await businessPreparationRequest(context, 'handover-preparations?' + q); try { return parseBatchPage(r.value, context.organizationId, site, page); } catch { return malformed(); } }),
    readMerchantHandover: (context: BusinessContext, id: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'handover-preparations/' + id); try { const b = parseHandoverBatch(r.value, context.organizationId); if (b.id !== id || r.response.headers.get('ETag') !== '\"v' + b.version + '\"') return malformed(); return b; } catch { return malformed(); } }),
    createMerchantHandover: (context: BusinessContext, site: string, shipmentIds: string[], key: string) => ports.lock(async () => { contactId(site); shipmentIds.forEach(contactId); const r = await businessPreparationRequest(context, 'handover-preparations', 'POST', { facilityId: site, shipmentIds }, key); try { const b = parseHandoverBatch(r.value, context.organizationId, site); if (r.response.headers.get('ETag') !== '\"v' + b.version + '\"') throw new Error(); return b; } catch { throw unknown(); } }),
    setMerchantHandoverItems: (context: BusinessContext, original: HandoverBatch, shipmentIds: string[], key: string) => ports.lock(async () => { contactId(original.id); shipmentIds.forEach(contactId); const r = await businessPreparationRequest(context, 'handover-preparations/' + original.id + '/items', 'PUT', { shipmentIds }, key, original.version); try { const b = parseHandoverBatch(r.value, context.organizationId, original.facilityId); if (b.id !== original.id || r.response.headers.get('ETag') !== '\"v' + b.version + '\"') throw new Error(); return b; } catch { throw unknown(); } }),
    checkMerchantHandover: (context: BusinessContext, original: HandoverBatch, input: WorkCheck, key: string) => ports.lock(async () => { contactId(original.id); contactId(input.parcelId); const r = await businessPreparationRequest(context, 'handover-preparations/' + original.id + '/checks', 'POST', input, key, original.version); try { const b = parseHandoverBatch(r.value, context.organizationId, original.facilityId); if (b.id !== original.id || r.response.headers.get('ETag') !== '\"v' + b.version + '\"') throw new Error(); return b; } catch { throw unknown(); } }),
    transitionMerchantHandover: (context: BusinessContext, original: HandoverBatch, action: 'READY' | 'REOPEN' | 'CANCEL', reason: string | null, key: string) => ports.lock(async () => { contactId(original.id); const r = await businessPreparationRequest(context, 'handover-preparations/' + original.id + '/transitions', 'POST', { action, reason }, key, original.version); try { const b = parseHandoverBatch(r.value, context.organizationId, original.facilityId); if (b.id !== original.id || r.response.headers.get('ETag') !== '\"v' + b.version + '\"') throw new Error(); return b; } catch { throw unknown(); } }),
    downloadMerchantHandover: (context: BusinessContext, id: string) => ports.lock(() => privateLabel(id, undefined, context.organizationId, true)),
    merchantWorkReceipt: (context: BusinessContext, op: WorkOperation, key: string) => ports.lock(async () => { contactId(key); const r = await businessPreparationRequest(context, 'facility-work-receipts/' + op + '/' + key); try { return parseWorkReceipt(r.value, op); } catch { return malformed(); } }),
    listMerchantFacilities: (context: BusinessContext, filters: { page: number; search?: string; state?: string; kind?: string; code?: string }) => ports.lock(async () => { const { search, ...query } = filters; const p = new URLSearchParams(Object.entries(query).map(([k, v]) => [k, String(v)])); p.set('size', '20'); const r = search ? await businessPreparationRequest(context, 'facilities/search', 'POST', { ...query, size: 20, search }) : await businessPreparationRequest(context, 'facilities?' + p); try { return parseFacilityPage(r.value, context.organizationId, filters.page); } catch { return malformed(); } }),
    readMerchantFacility: (context: BusinessContext, id: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'facilities/' + id); try { const f = parseFacility(r.value, context.organizationId, id); if (r.response.headers.get('ETag') !== '\"v' + f.version + '\"') return malformed(); return f; } catch { return malformed(); } }),
    saveMerchantFacility: (context: BusinessContext, input: FacilityInput, key: string, original?: MerchantFacility) => ports.lock(async () => { if (original) contactId(original.id); const r = await businessPreparationRequest(context, 'facilities' + (original ? '/' + original.id : ''), original ? 'PUT' : 'POST', input, key, original?.version); try { const f = parseFacility(r.value, context.organizationId, original?.id); if (r.response.status !== (original ? 200 : 201) || r.response.headers.get('ETag') !== '\"v' + f.version + '\"') throw new Error(); return f; } catch { throw unknown(); } }),
    archiveMerchantFacility: (context: BusinessContext, original: MerchantFacility, key: string) => ports.lock(async () => { contactId(original.id); const r = await businessPreparationRequest(context, 'facilities/' + original.id + '/archive', 'POST', undefined, key, original.version); try { const f = parseFacility(r.value, context.organizationId, original.id); if (r.response.headers.get('ETag') !== '\"v' + f.version + '\"') throw new Error(); return f; } catch { throw unknown(); } }),
    merchantFacilityReceipt: (context: BusinessContext, operation: FacilityOperation, key: string) => ports.lock(async () => { contactId(key); const r = await businessPreparationRequest(context, 'facility-receipts/' + operation + '/' + key); try { return parseFacilityReceipt(r.value, operation); } catch { return malformed(); } }),
    readMerchantFacilityDefault: (context: BusinessContext) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'facility-default'); try { const d = parseFacilityDefault(r.value); if (r.response.headers.get('ETag') !== '\"d' + d.version + '\"') return malformed(); return d; } catch { return malformed(); } }),
    setMerchantFacilityDefault: (context: BusinessContext, facilityId: string | null, version: number, key: string) => ports.lock(async () => { if (facilityId) contactId(facilityId); const r = await businessPreparationRequest(context, 'facility-default', 'PUT', { facilityId }, key, version, 'd'); try { const d = parseFacilityDefault(r.value); if (r.response.headers.get('ETag') !== '\"d' + d.version + '\"') throw new Error(); return d; } catch { throw unknown(); } }),
    readMerchantFacilityTeam: (context: BusinessContext, id: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'facilities/' + id + '/responsibilities'); try { const t = parseFacilityTeam(r.value, id); if (r.response.headers.get('ETag') !== '\"v' + t.version + '\"') return malformed(); return t; } catch { return malformed(); } }),
    saveMerchantFacilityTeam: (context: BusinessContext, id: string, items: FacilityResponsibility[], version: number, key: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'facilities/' + id + '/responsibilities', 'PUT', { items }, key, version); try { const t = parseFacilityTeam(r.value, id); if (r.response.headers.get('ETag') !== '\"v' + t.version + '\"') throw new Error(); return t; } catch { throw unknown(); } }),
    readMerchantFacilityMembers: (context: BusinessContext, id: string, page = 0) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'facilities/' + id + '/members?page=' + page + '&size=20'); try { return parseAssignmentMembers(r.value, page); } catch { return malformed(); } }),
    readBusinessOperations: (context: BusinessContext, parameters: URLSearchParams) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'operations-reports?' + parameters); try { return parseOperationsReport(r.value, context.organizationId); } catch { return malformed(); } }),
    listOrganizationContacts: (context: BusinessContext, filters: { page: number; search?: string; kind?: string; state?: string; facilityId?: string }) => ports.lock(async () => {
      const { search, ...query } = filters; const parameters = new URLSearchParams(Object.entries(query).map(([k, v]) => [k, String(v)])); parameters.set('size', '20');
      const r = search ? await businessPreparationRequest(context, 'contacts/search', 'POST', { ...query, size: 20, search }) : await businessPreparationRequest(context, 'contacts?' + parameters);
      try { return parseOrganizationContactPage(r.value, context.organizationId, filters.page); } catch { return malformed(); }
    }),
    duplicateOrganizationContacts: (context: BusinessContext, input: OrganizationContactInput) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'contact-duplicates', 'POST', { input }); try { return parseOrganizationContactPage(r.value, context.organizationId, 0); } catch { return malformed(); } }),
    readOrganizationContact: (context: BusinessContext, id: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'contacts/' + id); try { const c = parseOrganizationContact(r.value, context.organizationId, id); if (r.response.headers.get('ETag') !== '\"v' + c.version + '\"') return malformed(); return c; } catch { return malformed(); } }),
    saveOrganizationContact: (context: BusinessContext, input: OrganizationContactInput, key: string, original?: OrganizationContact) => ports.lock(async () => { if (original) contactId(original.id); const r = await businessPreparationRequest(context, 'contacts' + (original ? '/' + original.id : ''), original ? 'PUT' : 'POST', input, key, original?.version); try { const c = parseOrganizationContact(r.value, context.organizationId, original?.id); if (r.response.headers.get('ETag') !== '\"v' + c.version + '\"') throw new Error(); return c; } catch { throw unknown(); } }),
    organizationContactLifecycle: (context: BusinessContext, original: OrganizationContact, action: 'ARCHIVE' | 'RESTORE', key: string) => ports.lock(async () => { contactId(original.id); const r = await businessPreparationRequest(context, 'contacts/' + original.id + '/' + action.toLowerCase(), 'POST', undefined, key, original.version); try { const c = parseOrganizationContact(r.value, context.organizationId, original.id); if (r.response.headers.get('ETag') !== '\"v' + c.version + '\"') throw new Error(); return c; } catch { throw unknown(); } }),
    organizationContactReceipt: (context: BusinessContext, operation: ContactOperation, key: string) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'contact-receipts/' + operation + '/' + key); try { return parseContactReceipt(r.value, operation); } catch { return malformed(); } }),
    readOrganizationContactDefault: (context: BusinessContext, kind: OrganizationContactInput['kind'], facilityId: string | null) => ports.lock(async () => { const p = new URLSearchParams({ kind }); if (facilityId) { contactId(facilityId); p.set('facilityId', facilityId); } const r = await businessPreparationRequest(context, 'contact-defaults?' + p); try { const d = parseContactDefault(r.value, kind, facilityId); if (r.response.headers.get('ETag') !== '\"d' + d.version + '\"') return malformed(); return d; } catch { return malformed(); } }),
    setOrganizationContactDefault: (context: BusinessContext, kind: OrganizationContactInput['kind'], facilityId: string | null, id: string | null, version: number, key: string) => ports.lock(async () => { const p = new URLSearchParams({ kind }); if (facilityId) { contactId(facilityId); p.set('facilityId', facilityId); } if (id) contactId(id); const r = await businessPreparationRequest(context, 'contact-defaults?' + p, 'PUT', { contactId: id }, key, version, 'd'); try { const d = parseContactDefault(r.value, kind, facilityId); if (r.response.headers.get('ETag') !== '\"d' + d.version + '\"') throw new Error(); return d; } catch { throw unknown(); } }),
    previewOrganizationContacts: (context: BusinessContext, csv: string, facilityId: string | null, key: string) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'contact-imports', 'POST', { templateVersion: 'ORG_CONTACTS_CSV_1', facilityId, csv }, key); try { return parseContactImport(r.value, context.organizationId, 0); } catch { throw unknown(); } }),
    readOrganizationContactImport: (context: BusinessContext, id: string, page = 0) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'contact-imports/' + id + '?page=' + page + '&size=20'); try { return parseContactImport(r.value, context.organizationId, page, id); } catch { return malformed(); } }),
    listOrganizationContactImports: (context: BusinessContext, page = 0) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'contact-imports?page=' + page + '&size=20'); const v = r.value; if (!record(v) || !exact(v, ['items', 'page', 'size', 'hasNext']) || v.page !== page || v.size !== 20 || typeof v.hasNext !== 'boolean' || !Array.isArray(v.items) || v.items.length > 20) return malformed(); try { return { items: v.items.map(row => parseContactImport(row, context.organizationId, 0)), page, hasNext: v.hasNext }; } catch { return malformed(); } }),
    commitOrganizationContacts: (context: BusinessContext, id: string, rows: number[], version: number, key: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'contact-imports/' + id + '/commit', 'POST', { rows }, key, version); try { return parseContactImport(r.value, context.organizationId, 0, id); } catch { throw unknown(); } }),
    exportOrganizationContacts: (context: BusinessContext, filters: { search?: string; kind?: string; state?: string; facilityId?: string }) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'contact-exports', 'POST', filters); try { return parseContactExport(r.value, context.organizationId); } catch { return malformed(); } }),
    listOrganizationTasks: (context: BusinessContext, parameters: URLSearchParams) => ports.lock(async () => { const page = Number(parameters.get('page') ?? 0); if (!Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'action-tasks?' + parameters); try { return parseTaskPage(r.value, context.organizationId, page); } catch { return malformed(); } }),
    readOrganizationTask: (context: BusinessContext, id: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'action-tasks/' + id); try { const d = parseTaskDetail(r.value, context.organizationId, id); if (r.response.headers.get('ETag') !== '\"v' + d.task.version + '\"') return malformed(); return d; } catch { return malformed(); } }),
    createOrganizationTask: (context: BusinessContext, input: TaskInput, key: string) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'action-tasks', 'POST', input, key); try { const d = parseTaskDetail(r.value, context.organizationId); if (r.response.headers.get('ETag') !== '\"v' + d.task.version + '\"') throw new Error(); return d; } catch { throw unknown(); } }),
    organizationTaskCommand: (context: BusinessContext, id: string, operation: Exclude<ActionOperation, 'CREATE'>, input: Record<string, unknown>, version: number, key: string) => ports.lock(async () => { contactId(id); const suffix = operation === 'ASSIGNMENT' ? 'assignment' : operation === 'POLICY' ? 'policy' : operation === 'COMMENT' ? 'comments' : 'transitions'; const body = suffix === 'transitions' ? { ...input, action: operation } : input; const r = await businessPreparationRequest(context, 'action-tasks/' + id + '/' + suffix, operation === 'ASSIGNMENT' || operation === 'POLICY' ? 'PUT' : 'POST', body, key, version); try { const d = parseTaskDetail(r.value, context.organizationId, id); if (r.response.headers.get('ETag') !== '\"v' + d.task.version + '\"') throw new Error(); return d; } catch { throw unknown(); } }),
    organizationTaskReceipt: (context: BusinessContext, op: ActionOperation, key: string) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'action-task-receipts/' + op + '/' + key); try { return parseTaskReceipt(r.value, op); } catch { return malformed(); } }),
    organizationTaskCandidates: (context: BusinessContext, id: string, page = 0) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'action-tasks/' + id + '/assignment-candidates?page=' + page + '&size=20'); try { return parseAssignmentMembers(r.value, page); } catch { return malformed(); } }),
    organizationTaskNotices: (context: BusinessContext, page = 0) => ports.lock(async () => { const r = await businessPreparationRequest(context, 'action-notices?page=' + page + '&size=20'); try { return parseTaskNotices(r.value, context.organizationId, page); } catch { return malformed(); } }),
    markOrganizationTaskNoticeRead: (context: BusinessContext, id: string) => ports.lock(async () => { contactId(id); const r = await businessPreparationRequest(context, 'action-notices/' + id + '/read', 'POST'); try { const n = parseTaskNotice(r.value, context.organizationId); if (n.id !== id || !n.readAt) return malformed(); return n; } catch { return malformed(); } }),
    readBusinessFinance: (context: BusinessContext, parameters: URLSearchParams) => ports.lock(async () => { const page = Number(parameters.get('page') ?? 0); if (!Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipping-finance?' + parameters); try { return parseFinanceReport(r.value, context.organizationId, page); } catch { return malformed(); } }),
    exportBusinessReport: (context: BusinessContext, parameters: URLSearchParams, kind: 'OPERATIONS' | 'FINANCE', section: string) => ports.lock(async () => { if (!['trend', 'facility', 'creator', 'channel', 'service', 'route'].includes(section) || parameters.has('search')) throw new CustomerApiError('VALIDATION_FAILED'); const p = new URLSearchParams(parameters); for (const k of ['page', 'size', 'sort']) p.delete(k); p.set('kind', kind); p.set('section', section); const r = await businessPreparationRequest(context, 'shipping-report-exports?' + p); try { return parseReportExport(r.value, context.organizationId, kind, section); } catch { return malformed(); } }),
    readBusinessReportHistory: (context: BusinessContext, page = 0) => ports.lock(async () => { if (!Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipping-report-history?page=' + page + '&size=20'); try { return parseReportHistory(r.value, page); } catch { return malformed(); } }),
    readOrganizationManagement: (context: BusinessContext, parameters: URLSearchParams) => ports.lock(async () => {
      const p = new URLSearchParams(parameters); p.set('view', 'management'); const page = Number(p.get('page') ?? '0'); if (!Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await businessPreparationRequest(context, 'shipments?' + p, 'GET', undefined, undefined, undefined, 'v', 'application/vnd.argopost.business-management.v2+json'); try { return parseOrganizationPage(r.value, context.organizationId, page, value => businessShipment(value, context), handlingValue); } catch { return malformed(); }
    }),
    exportOrganizationShipments: (context: BusinessContext, parameters: URLSearchParams, includePii = false, ids?: string[]) => ports.lock(async () => {
      if (typeof includePii !== 'boolean' || ids !== undefined && (!ids.length || ids.length > 20 || new Set(ids).size !== ids.length)) throw new CustomerApiError('VALIDATION_FAILED');
      try { ids?.forEach(managementId); } catch { throw new CustomerApiError('VALIDATION_FAILED'); }
      const p = new URLSearchParams(parameters); for (const key of ['view', 'page', 'size']) p.delete(key); p.set('includePii', String(includePii)); if (ids) p.set('ids', ids.join(','));
      const r = await businessPreparationRequest(context, 'shipment-exports?' + p); try { return parseOrganizationExport(r.value, context.organizationId, includePii); } catch { return malformed(); }
    }),
    readBusinessAssignment: (context: BusinessContext, id: string) => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipments/' + id + '/assignment'); try { const data = parseAssignment(r.value, context.organizationId, id); if (r.response.headers.get('ETag') !== '"a' + data.version + '"') malformed(); return data; } catch { return malformed(); }
    }),
    updateBusinessAssignment: (context: BusinessContext, id: string, assigneeAccountId: string | null, reasonCode: string, expected: number, key: string) => ports.lock(async () => {
      if (!uuid.test(id) || !['INITIAL_ASSIGNMENT', 'REASSIGNMENT', 'UNASSIGNMENT'].includes(reasonCode)) throw new CustomerApiError('VALIDATION_FAILED'); try { if (assigneeAccountId !== null) managementId(assigneeAccountId); } catch { throw new CustomerApiError('VALIDATION_FAILED'); }
      const r = await businessPreparationRequest(context, 'shipments/' + id + '/assignment', 'PUT', { assigneeAccountId, reasonCode }, key, expected, 'a'); try { const data = parseAssignment(r.value, context.organizationId, id); if (data.version !== expected + 1 || data.assigneeAccountId !== assigneeAccountId || r.response.headers.get('ETag') !== '"a' + data.version + '"') malformed(); return data; } catch { throw unknown(); }
    }),
    readBusinessAssignmentReceipt: (context: BusinessContext, key: string) => ports.lock(async () => { if (!uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipment-assignment-receipts/' + key); try { return parseAssignmentReceipt(r.value); } catch { return malformed(); } }),
    readBusinessAssignmentMembers: (context: BusinessContext, id: string, page = 0) => ports.lock(async () => { if (!uuid.test(id) || !Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipments/' + id + '/assignment-candidates?page=' + page + '&size=20'); try { return parseAssignmentMembers(r.value, page); } catch { return malformed(); } }),
    readBusinessInternalHistory: (context: BusinessContext, id: string, page = 0) => ports.lock(async () => { if (!uuid.test(id) || !Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipments/' + id + '/internal-history?page=' + page + '&size=20'); try { return parseInternalHistory(r.value, page); } catch { return malformed(); } }),
    readPickupStatus: (shipment: PilotShipment | BusinessShipmentView['shipment'], context?: BusinessContext) => ports.lock(async () => {
      const path = pickupPath(shipment, context);
      const { value: v, response } = context ? await businessPreparationRequest(context, path) : await pilotRead(path);
      if (response.headers.get('Cache-Control') !== 'no-store' || !record(v)
          || !exact(v, ['version', 'cancelled', 'changeAllowed', 'startsAt', 'endsAt', 'zoneId', 'recordedAt',
            ...(v.recovery === 'AVAILABLE' || v.recovery === 'PENDING' ? ['recovery'] : [])])
          || v.recovery && (v.cancelled || v.changeAllowed)
          || !version(v.version) || response.headers.get('ETag') !== '"v' + v.version + '"'
          || !validWindow(v) || !date(v.recordedAt) || !v.recordedAt.endsWith('Z')
          || typeof v.changeAllowed !== 'boolean' || typeof v.cancelled !== 'boolean'
          || v.cancelled && (v.changeAllowed || v.version === 1)) malformed();
      return v as PickupStatus;
    }),
    readPickupAlternatives: (shipment: PilotShipment | BusinessShipmentView['shipment'], expected: number,
                             page: number, context?: BusinessContext) => ports.lock(async () => {
      if (!version(expected) || !Number.isInteger(page) || page < 0 || page > 9999) throw new CustomerApiError('VALIDATION_FAILED');
      const path = pickupPath(shipment, context) + '/slots?page=' + page;
      const result = context ? await businessPreparationRequest(context, path, 'GET', undefined, undefined, expected)
        : await pilotRead(path, 65536, expected);
      if (result.response.headers.get('Cache-Control') !== 'no-store') malformed();
      return pickupPage(result.value, page);
    }),
    changePickup: (shipment: PilotShipment | BusinessShipmentView['shipment'], edit: PickupEdit, context?: BusinessContext) => ports.lock(async () => {
      const { key, expected, slot } = edit;
      if (!uuid.test(key) || !version(expected) || !Number.isSafeInteger(expected + 1)
          || slot !== undefined && (!slot || !uuid.test(slot.slotId) || !version(slot.slotVersion)))
        throw new CustomerApiError('VALIDATION_FAILED');
      if (edit.consent && !slot) throw new CustomerApiError('VALIDATION_FAILED');
      const path = pickupPath(shipment, context) + (edit.consent ? '/consent' : slot ? '/reschedule' : '/cancel');
      const body = slot ? { slotId: slot.slotId, slotVersion: slot.slotVersion } : {};
      const { value: v, response } = context ? await businessPreparationRequest(context, path, 'POST', body, key, expected)
        : await pilotWrite(path, body, '"v' + expected + '"', key);
      if (response.status !== 200 || response.headers.get('Cache-Control') !== 'no-store'
          || !record(v) || !exact(v, ['version', 'operation', 'recordedAt']) || v.version !== (edit.consent ? expected : expected + 1)
          || v.operation !== (edit.consent ? 'CONSENT' : slot ? 'RESCHEDULE' : 'CANCEL') || !date(v.recordedAt) || !v.recordedAt.endsWith('Z')) throw unknown();
      return { version: v.version, recordedAt: v.recordedAt };
    }),
    readPickupSlots: (draft: ShippingDraft | BusinessPreparation, originCode: string, destinationCode: string,
                       page: number, context?: BusinessContext, service?: ExtraService) => ports.lock(async () => {
      if (!uuid.test(draft.id) || !version(draft.version) || !Number.isInteger(page) || page < 0 || page > 9999
          || !text(originCode, 32) || !text(destinationCode, 32)
          || (context ? !('organizationId' in draft) || draft.organizationId !== context.organizationId
            : !('accountId' in draft) || draft.accountId !== state.subject?.accountId)) throw new CustomerApiError('VALIDATION_FAILED');
      const path = draft.id + '/pickup-slots?' + new URLSearchParams({ originCode, destinationCode, page: String(page), ...(service ? { serviceCode: service } : {}) });
      const result = context
        ? await businessPreparationRequest(context, 'shipment-preparations/' + path, 'GET', undefined, undefined, draft.version)
        : await pilotRead('shipment-drafts/' + path, 65536, draft.version);
      if (result.response.headers.get('Cache-Control') !== 'no-store') malformed();
      return pickupPage(result.value, page);
    }),
    readBusinessCatalog: (context: BusinessContext) => ports.lock(async (): Promise<BusinessCatalog> => {
      const { value: v } = await businessPreparationRequest(context, 'shipping-catalog');
      if (!record(v) || !exact(v, ['simulation', 'serviceCode', 'quoteEnabled', 'bookingEnabled', 'coverage', 'tariff', 'contract', 'paymentMethod', 'payer', 'paymentCollectionEnabled'], ['pickupEnabled','codMaximumVnd','pickupCodEnabled','dropOffOffers','roadOptionsEnabled'])
          || ('codMaximumVnd' in v && (!version(v.codMaximumVnd) || v.codMaximumVnd > 10_000_000))
          || ('pickupCodEnabled' in v && (v.pickupCodEnabled !== true || !v.codMaximumVnd || v.pickupEnabled !== true)) || Object.hasOwn(v, 'pickupEnabled') && v.pickupEnabled !== true || v.simulation !== true || v.serviceCode !== 'ROAD_STANDARD' || typeof v.quoteEnabled !== 'boolean' || typeof v.bookingEnabled !== 'boolean' || v.paymentMethod !== 'CASH_ON_HANDOVER' || v.payer !== 'SENDER' || v.paymentCollectionEnabled !== false) malformed();
      catalogFacts(v.coverage, v.tariff); serviceFacts(v); const c = v.contract;
      if (c !== null && (!record(c) || !exact(c, ['id', 'organizationId', 'version', 'tariffVersion', 'state', 'effectiveFrom', 'effectiveTo']) || typeof c.id !== 'string' || !uuid.test(c.id) || c.organizationId !== context.organizationId || !version(c.version) || !text(c.tariffVersion, 64) || !['ACTIVE', 'SUSPENDED'].includes(String(c.state)) || !date(c.effectiveFrom) || c.effectiveTo !== null && !date(c.effectiveTo))) malformed();
      if ((v.quoteEnabled || v.bookingEnabled) && (!record(c) || c.state !== 'ACTIVE' || !record(v.tariff) || c.tariffVersion !== v.tariff.version)) malformed(); return v as BusinessCatalog;
    }),
    createBusinessQuote: (context: BusinessContext, draft: BusinessPreparation, originCode: string, destinationCode: string, ordinaryGoodsConfirmed: boolean, key: string, selection?: PickupSlot | number, service?: ExtraService, pickupAmount?: number) => ports.lock(async () => {
      if (draft.organizationId !== context.organizationId || !uuid.test(draft.id)) throw new CustomerApiError('VALIDATION_FAILED');
      const slot = typeof selection === 'number' ? undefined : selection;
      if (pickupAmount !== undefined && !slot) throw new CustomerApiError('VALIDATION_FAILED');
      const codAmountVnd = typeof selection === 'number' ? selection : pickupAmount;
      if (codAmountVnd !== undefined && (!version(codAmountVnd) || codAmountVnd > 10_000_000 || (service && (originCode !== 'SIM-A1' || destinationCode !== 'SIM-A2')))) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await businessPreparationRequest(context, 'shipment-preparations/' + draft.id + '/quotes', 'POST', {
        ...quoteBody(originCode, destinationCode, ordinaryGoodsConfirmed, slot, service),
        ...(codAmountVnd === undefined ? {} : { codAmountVnd }),
      }, key, draft.version);
      try { const v = businessQuoteView(r.value, context); if (v.codAmountVnd !== codAmountVnd || !!v.pickup !== !!slot || v.quote.preparationId !== draft.id || v.quote.preparationVersion !== draft.version || v.quote.facilityId !== draft.facilityId || v.quote.creatorAccountId !== access?.accountId || v.quote.route.originCode !== originCode || v.quote.route.destinationCode !== destinationCode) malformed(); return v; } catch { throw unknown(); }
    }),
    readBusinessQuote: (context: BusinessContext, id: string) => ports.lock(async () => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipping-quotes/' + id), v = businessQuoteView(r.value, context); if (v.quote.id !== id) malformed(); return v; }),
    businessShippingReceipt: (context: BusinessContext, kind: 'quote' | 'booking', key: string) => ports.lock(async () => {
      if (!uuid.test(key) || !['quote', 'booking'].includes(kind)) throw new CustomerApiError('VALIDATION_FAILED'); const { value: v } = await businessPreparationRequest(context, 'shipping-' + kind + '-receipts/' + key); if (!record(v) || !exact(v, ['targetId', 'outcome']) || typeof v.targetId !== 'string' || !uuid.test(v.targetId) || v.outcome !== 'COMMITTED') malformed(); return { targetId: v.targetId };
    }),
    confirmBusinessBooking: (context: BusinessContext, draft: BusinessPreparation, quoteId: string, key: string) => ports.lock(async () => {
      if (draft.organizationId !== context.organizationId || !uuid.test(draft.id) || !uuid.test(quoteId)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipment-preparations/' + draft.id + '/bookings', 'POST', { quoteId }, key, draft.version);
      try { const v = businessShipment(r.value, context); if (v.shipment.preparationId !== draft.id || v.shipment.preparationVersion !== draft.version || v.shipment.facilityId !== draft.facilityId || v.shipment.creatorAccountId !== access?.accountId || v.shipment.quote.id !== quoteId || r.response.headers.get('ETag') !== '"v1"') malformed(); return v; } catch { throw unknown(); }
    }),
    readBusinessShipment: (context: BusinessContext, id: string) => ports.lock(async () => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipments/' + id), v = businessShipment(r.value, context); if (v.shipment.id !== id || r.response.headers.get('ETag') !== '"v1"') malformed(); return v; }),
    readBusinessHandling: (context: BusinessContext, id: string) => ports.lock(async () => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipments/' + id + '/handling'); return handlingValue(r.value, id); }),
    readBusinessTrackingReference: (context: BusinessContext, id: string) => ports.lock(async () => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipments/' + id + '/tracking-reference'); return trackingReference(r.value); }),
    listBusinessShipments: (context: BusinessContext, page = 0, search = '') => ports.lock(async () => {
      if (!Number.isSafeInteger(page) || page < 0 || search.length > 160) throw new CustomerApiError('VALIDATION_FAILED'); const { value: v } = await businessPreparationRequest(context, 'shipments?' + new URLSearchParams({ page: String(page), size: '20', search })); if (!record(v) || !exact(v, ['items', 'page', 'size', 'hasNext']) || v.page !== page || v.size !== 20 || typeof v.hasNext !== 'boolean' || !Array.isArray(v.items) || v.items.length > 20) malformed(); const items = v.items.map(i => businessShipment(i, context)); if (new Set(items.map(i => i.shipment.id)).size !== items.length) malformed(); return { items, page, size: 20, hasNext: v.hasNext };
    }),
    downloadBusinessLabel: (context: BusinessContext, id: string) => ports.lock(() => privateLabel(id, undefined, context.organizationId)),
    listBusinessPreparations: (context: BusinessContext, page = 0) => ports.lock(async (): Promise<BusinessPreparationPage> => {
      if (!Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED');
      const { value } = await businessPreparationRequest(context, 'shipment-preparations?page=' + page + '&size=20');
      if (!record(value) || !exact(value, ['items', 'page', 'size', 'hasNext']) || value.page !== page || value.size !== 20 || typeof value.hasNext !== 'boolean' || !Array.isArray(value.items) || value.items.length > 20) malformed();
      const items = value.items.map(v => businessPreparation(v, context)); if (items.some(v => v.state !== 'DRAFT') || new Set(items.map(v => v.id)).size !== items.length) malformed();
      return { items, page, size: 20, hasNext: value.hasNext };
    }),
    readBusinessPreparation: (context: BusinessContext, id: string) => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipment-preparations/' + id), d = businessPreparation(r.value, context, r.response); if (d.id !== id) malformed(); return d;
    }),
    saveBusinessPreparation: (context: BusinessContext, input: BusinessPreparationInput, key: string, original?: BusinessPreparation) => ports.lock(async () => {
      if (original && (original.organizationId !== context.organizationId || !uuid.test(original.id))) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await businessPreparationRequest(context, 'shipment-preparations' + (original ? '/' + original.id : ''), original ? 'PUT' : 'POST', input, key, original?.version);
      try { const d = businessPreparation(r.value, context, r.response); if (d.state !== 'DRAFT' || original && d.id !== original.id) malformed(); return d; } catch { throw unknown(); }
    }),
    archiveBusinessPreparation: (context: BusinessContext, original: BusinessPreparation, key: string) => ports.lock(async () => {
      if (original.organizationId !== context.organizationId || !uuid.test(original.id)) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await businessPreparationRequest(context, 'shipment-preparations/' + original.id + '/archive', 'POST', undefined, key, original.version);
      try { const d = businessPreparation(r.value, context, r.response); if (d.state !== 'ARCHIVED' || d.id !== original.id) malformed(); return d; } catch { throw unknown(); }
    }),
    businessPreparationReceipt: (context: BusinessContext, operation: BusinessPreparationOperation, key: string) => ports.lock(async () => {
      if (!['CREATE', 'UPDATE', 'ARCHIVE', 'IMPORT_PREVIEW', 'IMPORT_COMMIT'].includes(operation) || !uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED');
      const { value } = await businessPreparationRequest(context, 'shipping-preparation-receipts/' + operation + '/' + key);
      if (!record(value) || !exact(value, ['operationId', 'targetId', 'outcome', 'version']) || value.operationId !== operation || value.outcome !== 'COMMITTED' || typeof value.targetId !== 'string' || !uuid.test(value.targetId) || !version(value.version)) malformed();
      return value as { operationId: BusinessPreparationOperation; targetId: string; outcome: 'COMMITTED'; version: number };
    }),
    listBusinessImports: (context: BusinessContext, page = 0) => ports.lock(async () => {
      if (!Number.isSafeInteger(page) || page < 0) throw new CustomerApiError('VALIDATION_FAILED');
      const { value } = await businessPreparationRequest(context, 'shipment-imports?page=' + page + '&size=20');
      if (!record(value) || !exact(value, ['items', 'page', 'size', 'hasNext']) || value.page !== page || value.size !== 20 || typeof value.hasNext !== 'boolean' || !Array.isArray(value.items) || value.items.length > 20) malformed();
      const items = value.items.map(v => importJob(v, context)); if (new Set(items.map(v => v.id)).size !== items.length) malformed();
      return { items, page, size: 20, hasNext: value.hasNext };
    }),
    readBusinessImport: (context: BusinessContext, id: string, page = 0) => ports.lock(async () => {
      if (!uuid.test(id) || !Number.isSafeInteger(page) || page < 0 || page > 100) throw new CustomerApiError('VALIDATION_FAILED'); const r = await businessPreparationRequest(context, 'shipment-imports/' + id + '?page=' + page + '&size=20'), result = importJob(r.value, context, r.response); if (result.id !== id || result.page !== page) malformed(); return result;
    }),
    previewBusinessImport: (context: BusinessContext, csv: string, key: string, facilityId?: string | null) => ports.lock(async () => {
      if (facilityId) contactId(facilityId); const r = await businessPreparationRequest(context, 'shipment-imports', 'POST', { templateVersion: 'BUSINESS_CSV_V1', csv, ...(facilityId ? { facilityId } : {}) }, key);
      try { const result = importJob(r.value, context, r.response); if (result.state !== 'PREVIEW' || result.page !== 0 || result.facilityId !== (facilityId ?? null)) malformed(); return result; } catch { throw unknown(); }
    }),
    commitBusinessImport: (context: BusinessContext, job: BusinessImportJob, rows: number[], key: string) => ports.lock(async () => {
      if (job.organizationId !== context.organizationId || !uuid.test(job.id) || !rows.length || rows.length > 20 || new Set(rows).size !== rows.length) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await businessPreparationRequest(context, 'shipment-imports/' + job.id + '/commit', 'POST', { rows }, key, job.version);
      try { const result = importJob(r.value, context, r.response); if (result.id !== job.id || result.page !== 0 || result.facilityId !== job.facilityId) malformed(); return result; } catch { throw unknown(); }
    }),
    businessImportTemplate: (context: BusinessContext) => ports.lock(async () => {
      if (!uuid.test(context.organizationId)) throw new CustomerApiError('VALIDATION_FAILED'); await ensureAccess(); const current = generation;
      let response: Response; try { response = await ports.fetch('/api/v1/merchant-organizations/' + context.organizationId + '/shipment-import-template?format=csv', { headers: { Authorization: 'Bearer ' + access!.accessToken }, credentials: 'same-origin', mode: 'same-origin', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer', signal: AbortSignal.timeout(30000) }); } catch { throw new CustomerApiError('NETWORK_UNAVAILABLE'); }
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); if (!response.ok) throw new CustomerApiError('REQUEST_REJECTED', response.status);
      if (response.headers.get('Cache-Control') !== 'no-store' || !response.headers.get('Content-Type')?.startsWith('text/csv')) malformed(); const text = await response.text(); if (new TextEncoder().encode(text).length > 262144) malformed(); return new Blob([text], { type: 'text/csv;charset=utf-8' });
    }),
    businessDashboard: (context: BusinessContext, query: URLSearchParams) => ports.lock(async () => {
      if (!uuid.test(context.organizationId) || [...query.keys()].some(k => !['from', 'to', 'interval'].includes(k) || query.getAll(k).length !== 1)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation;
      const { value, response } = await request('merchant-organizations/' + context.organizationId + '/dashboard?' + query, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (response.headers.get('Cache-Control') !== 'no-store') malformed(); return parseBusinessReport(value, context, query);
    }),
    readProfile: () => ports.lock(async () => {
      await ensureAccess(); const current = generation, result = await request('customer/profile', 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); return profile(result.value, result.response);
    }),
    updateProfile: (input: ProfileInput, etag: string, key: string) => ports.lock(async () => {
      if (!/^"v[1-9][0-9]*"$/.test(etag) || !uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation, challenge = await csrf();
      const result = await request('customer/profile', 'PUT', JSON.stringify(input), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'If-Match': etag, 'Idempotency-Key': key });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); try { return profile(result.value, result.response); } catch { throw unknown(); }
    }),
    profileReceipt: (key: string) => ports.lock(async () => {
      if (!uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation;
      const { value } = await request('onboarding-receipts/updateCustomerProfile/' + key, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (!record(value) || !exact(value, ['operationId', 'targetId', 'outcome', 'version']) || value.operationId !== 'updateCustomerProfile' || typeof value.targetId !== 'string' || !uuid.test(value.targetId) || value.outcome !== 'COMMITTED' || !version(value.version)) malformed();
      return { targetId: value.targetId, version: value.version };
    }),
    requestBusinessContact: (applicationId: string, email: string, key: string) => ports.lock(async () => {
      if (!uuid.test(applicationId) || !uuid.test(key) || !email || email.length > 254) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation, challenge = await csrf();
      const r = await request('customer/business-contact-proofs', 'POST', JSON.stringify({ applicationId, email }), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      try { if (r.response.status !== 202 || r.response.headers.get('Cache-Control') !== 'no-store' || !record(r.value) || !exact(r.value, ['requestId', 'accepted']) || typeof r.value.requestId !== 'string' || !uuid.test(r.value.requestId) || r.value.accepted !== true) malformed(); return { requestId: r.value.requestId, accepted: true }; } catch { throw unknown(); }
    }),
    confirmBusinessContact: (applicationId: string, proofId: string, proof: string, key: string) => ports.lock(async () => {
      if (!uuid.test(applicationId) || !uuid.test(proofId) || !uuid.test(key) || !/^[A-Za-z0-9_-]{43}$/.test(proof)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation, challenge = await csrf();
      const r = await request('customer/business-contact-confirmations', 'POST', JSON.stringify({ applicationId, proofId, proof }), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      try { const v = r.value; if (r.response.status !== 200 || r.response.headers.get('Cache-Control') !== 'no-store' || !record(v) || !exact(v, ['id', 'applicationId', 'verifiedAt', 'expiresAt']) || typeof v.id !== 'string' || !uuid.test(v.id) || v.applicationId !== applicationId || !date(v.verifiedAt) || !date(v.expiresAt) || Date.parse(v.expiresAt) <= Date.parse(v.verifiedAt) || Date.parse(v.expiresAt) - Date.parse(v.verifiedAt) > 900000) malformed(); return { id: v.id, applicationId, verifiedAt: v.verifiedAt, expiresAt: v.expiresAt }; } catch { throw unknown(); }
    }),
    listApplications: (page = 0, search = '', state = '') => ports.lock(async (): Promise<ApplicationPage> => {
      if (!Number.isSafeInteger(page) || page < 0 || search.length > 160) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation, query = new URLSearchParams({ page: String(page), size: '20', ...(search ? { search } : {}), ...(state ? { state } : {}) });
      const { value } = await request('merchant-applications?' + query, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken }, 4 * 1024 * 1024);
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (!record(value) || !exact(value, ['items', 'page', 'size', 'hasNext']) || !Array.isArray(value.items) || value.items.length > 20 || value.page !== page || value.size !== 20 || typeof value.hasNext !== 'boolean') malformed();
      return { items: value.items.map(application), page, size: 20, hasNext: value.hasNext };
    }),
    readApplication: (id: string) => ports.lock(async (): Promise<VersionedApplication> => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); await ensureAccess(); const current = generation;
      const result = await request('merchant-applications/' + id, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); const value = application(result.value), etag = result.response.headers.get('ETag'); if (value.id !== id || etag !== '"v' + value.version + '"') malformed(); return { application: value, etag };
    }),
    applicationRequirements: (id: string) => ports.lock(async () => {
      if (!applicationId(id)) throw new CustomerApiError('VALIDATION_FAILED'); await ensureAccess(); const current = generation;
      const r = await request('merchant-applications/' + id + '/requirements', 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      try { if (r.response.headers.get('Cache-Control') !== 'no-store') malformed(); return parseApplicationRequirements(r.value, id); } catch { throw new CustomerApiError('RESPONSE_INVALID'); }
    }),
    readApplicationEvidence: (id: string, evidence: string) => ports.lock(async () => {
      if (!applicationId(id) || !applicationId(evidence)) throw new CustomerApiError('VALIDATION_FAILED'); await ensureAccess(); const current = generation;
      const r = await request('merchant-applications/' + id + '/evidence/' + evidence, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      try { const result = parseApplicationEvidence(r.value, id); if (result.id !== evidence || r.response.headers.get('Cache-Control') !== 'no-store' || r.response.headers.get('ETag') !== '"v' + result.version + '"') malformed(); return result; } catch { throw new CustomerApiError('RESPONSE_INVALID'); }
    }),
    uploadApplicationEvidence: (id: string, purpose: EvidencePurpose, file: File, key: string) => ports.lock(async () => {
      if (!applicationId(id) || !applicationId(key) || !['REGISTRATION', 'REPRESENTATIVE_AUTHORIZATION'].includes(purpose) || !(file instanceof File) || file.size < 1 || file.size > 5242880 || !['application/pdf', 'image/png', 'image/jpeg'].includes(file.type)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation, challenge = await csrf(), body = new FormData(); body.append('purpose', purpose); body.append('file', file, 'evidence');
      const r = await request('merchant-applications/' + id + '/evidence', 'POST', body, { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      try { const result = parseApplicationEvidence(r.value, id); if (r.response.status !== 201 || r.response.headers.get('Cache-Control') !== 'no-store' || r.response.headers.get('ETag') !== '"v' + result.version + '"' || result.purpose !== purpose) malformed(); return result; } catch { throw unknown(); }
    }),
    applicationCommand: (id: string, operation: 'submit' | 'resubmit' | 'withdrawal', value: string, etag: string, key: string) => ports.lock(async (): Promise<VersionedApplication> => {
      if (!applicationId(id) || !applicationId(key) || !['submit', 'resubmit', 'withdrawal'].includes(operation) || !/^"v[1-9][0-9]*"$/.test(etag) || !value.trim() || [...value].length > (operation === 'withdrawal' ? 300 : 160) || value.normalize('NFC') !== value || /[\p{Cc}\p{Cs}\u2028\u2029]/u.test(value)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation, challenge = await csrf();
      const r = await request('merchant-applications/' + id + '/' + operation, 'POST', JSON.stringify(operation === 'withdrawal' ? { reason: value } : { organizationDisplayName: value }), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key, 'If-Match': etag });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      try { const result = application(r.value); if (result.id !== id || r.response.status !== 200 || r.response.headers.get('Cache-Control') !== 'no-store' || r.response.headers.get('ETag') !== '"v' + result.version + '"') malformed(); return { application: result, etag: '"v' + result.version + '"' }; } catch { throw unknown(); }
    }),
    createApplication: (input: ApplicationDraft, key: string) => ports.lock(() => applicationWrite('merchant-applications', 'POST', input, key)),
    updateApplication: (id: string, input: ApplicationDraft, etag: string, key: string) => ports.lock(() => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); return applicationWrite('merchant-applications/' + id, 'PUT', input, key, etag);
    }),
    applicationReceipt: (operation: 'createApplicationDraft' | 'updateApplicationDraft', key: string) => ports.lock(async () => {
      if (!uuid.test(key) || !['createApplicationDraft', 'updateApplicationDraft'].includes(operation)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation;
      const { value } = await request('onboarding-receipts/' + operation + '/' + key, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (!record(value) || !exact(value, ['operationId', 'targetId', 'outcome', 'version']) || value.operationId !== operation || typeof value.targetId !== 'string' || !uuid.test(value.targetId) || value.outcome !== 'COMMITTED' || !version(value.version)) malformed(); return { targetId: value.targetId, version: value.version };
    }),
    readPilotCatalog: () => ports.lock(async (): Promise<PilotCatalog> => {
      const { value: v } = await pilotRead('shipping-catalog');
      if (!record(v) || !exact(v, ['simulation', 'serviceCode', 'quoteEnabled', 'bookingEnabled', 'coverage', 'tariff', 'paymentMethod', 'payer', 'paymentCollectionEnabled'], ['pickupEnabled','codMaximumVnd','pickupCodEnabled','dropOffOffers','roadOptionsEnabled'])
          || ('codMaximumVnd' in v && (!version(v.codMaximumVnd) || v.codMaximumVnd > 5_000_000))
          || ('pickupCodEnabled' in v && (v.pickupCodEnabled !== true || !v.codMaximumVnd || v.pickupEnabled !== true))
          || Object.hasOwn(v, 'pickupEnabled') && v.pickupEnabled !== true || v.simulation !== true || v.serviceCode !== 'ROAD_STANDARD' || v.quoteEnabled !== true || v.bookingEnabled !== true || v.paymentMethod !== 'CASH_ON_HANDOVER' || v.payer !== 'SENDER' || v.paymentCollectionEnabled !== false || !record(v.coverage) || !record(v.tariff)) malformed();
      catalogFacts(v.coverage, v.tariff); serviceFacts(v); return v as PilotCatalog;
    }),
    createPilotQuote: (draft: string, version: number, originCode: string, destinationCode: string, ordinaryGoodsConfirmed: boolean, key: string, slot?: PickupSlot, service?: ExtraService, codAmountVnd?: number) => ports.lock(async () => {
      if (!uuid.test(draft) || !Number.isSafeInteger(version) || version < 1
          || (codAmountVnd !== undefined && (!Number.isSafeInteger(codAmountVnd) || codAmountVnd < 1 || codAmountVnd > 5_000_000
              || (service && (originCode !== 'SIM-A1' || destinationCode !== 'SIM-A2'))))) throw new CustomerApiError('VALIDATION_FAILED');
      const result = await pilotWrite('shipment-drafts/' + draft + '/quotes', {
        ...quoteBody(originCode, destinationCode, ordinaryGoodsConfirmed, slot, service),
        ...(codAmountVnd === undefined ? {} : { codAmountVnd }),
      }, '"v' + version + '"', key);
      try { const value = quoteView(result.value); if (value.codAmountVnd !== codAmountVnd || !!value.pickup !== !!slot || value.quote.draftId !== draft || value.quote.draftVersion !== version || value.quote.route.originCode !== originCode || value.quote.route.destinationCode !== destinationCode) malformed(); return value; } catch { throw unknown(); }
    }),
    readPilotQuote: (id: string) => ports.lock(async () => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await pilotRead('shipping-quotes/' + id); const v = quoteView(r.value); if (v.quote.id !== id) malformed(); return v; }),
    pilotQuoteReceipt: (key: string) => ports.lock(async () => { if (!uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await pilotRead('quote-receipts/' + key); if (!record(r.value) || !exact(r.value, ['targetId', 'outcome']) || typeof r.value.targetId !== 'string' || !uuid.test(r.value.targetId) || r.value.outcome !== 'COMMITTED') malformed(); return { targetId: r.value.targetId }; }),
    confirmPilotBooking: (draft: string, version: number, quoteId: string, key: string) => ports.lock(async () => { if (!uuid.test(draft) || !uuid.test(quoteId) || !Number.isSafeInteger(version) || version < 1) throw new CustomerApiError('VALIDATION_FAILED'); const r = await pilotWrite('shipment-drafts/' + draft + '/bookings', { quoteId }, '"v' + version + '"', key); try { const v = shipmentView(r.value); if (v.shipment.draftId !== draft || v.shipment.draftVersion !== version || v.shipment.quote.id !== quoteId) malformed(); return v; } catch { throw unknown(); } }),
    pilotBookingReceipt: (key: string) => ports.lock(async () => { if (!uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await pilotRead('booking-receipts/' + key); if (!record(r.value) || !exact(r.value, ['targetId', 'outcome']) || typeof r.value.targetId !== 'string' || !uuid.test(r.value.targetId) || r.value.outcome !== 'COMMITTED') malformed(); return { targetId: r.value.targetId }; }),
    readAfterSales: (id: string, parcels: readonly string[], context?: BusinessContext) => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED');
      const path = 'shipments/' + id + '/after-sales';
      const r = context ? await businessPreparationRequest(context, path) : await pilotRead(path);
      if (r.response.headers.get('Cache-Control') !== 'no-store') malformed();
      try { return decodeAfterSales(r.value, id, parcels); } catch { return malformed(); }
    }),
    readPersonalLinehaulTracking: (id: string, parcels: readonly string[], afterEvent?: string, schema: LinehaulSchema = 'PRIVATE_LINEHAUL_TRACKING_1') => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await pilotRead('shipments/' + id + '/tracking?' + trackingQuery(afterEvent, schema));
      try { return decodeLinehaulTimeline(r.value, id, parcels, afterEvent, schema); } catch { return malformed(); }
    }),
    readBusinessLinehaulTracking: (context: BusinessContext, id: string, parcels: readonly string[], afterEvent?: string, schema: LinehaulSchema = 'PRIVATE_LINEHAUL_TRACKING_1') => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await businessPreparationRequest(context, 'shipments/' + id + '/tracking?' + trackingQuery(afterEvent, schema));
      try { return decodeLinehaulTimeline(r.value, id, parcels, afterEvent, schema); } catch { return malformed(); }
    }),
    readPersonalDeliveryTracking: (id: string, parcels: readonly string[], afterEvent?: string) => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await pilotRead('shipments/' + id + '/tracking?' + deliveryTrackingQuery(afterEvent));
      try { return decodeDeliveryTimeline(r.value, id, parcels, afterEvent); } catch { return malformed(); }
    }),
    readBusinessDeliveryTracking: (context: BusinessContext, id: string, parcels: readonly string[], afterEvent?: string) => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED');
      const r = await businessPreparationRequest(context, 'shipments/' + id + '/tracking?' + deliveryTrackingQuery(afterEvent));
      try { return decodeDeliveryTimeline(r.value, id, parcels, afterEvent); } catch { return malformed(); }
    }),
    readPilotHandling: (id: string) => ports.lock(async () => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED');const r = await pilotRead('shipments/' + id + '/handling');return handlingValue(r.value, id); }),
    shipmentNoticeCapability: (c?: BusinessContext) => ports.lock(async () => { const r = await shipmentNoticeRequest(c, '/capability'); try { return decodeNoticeCapability(r.value, noticeScope(c)); } catch { return malformed(); } }),
    shipmentNotices: (c?: BusinessContext, page = 0) => ports.lock(async () => { if (!Number.isSafeInteger(page) || page < 0 || page > MAX_NOTICE_PAGE) throw new CustomerApiError('VALIDATION_FAILED'); const r = await shipmentNoticeRequest(c, '?page=' + page + '&size=20'); try { return decodeNoticePage(r.value, noticeScope(c), page); } catch { return malformed(); } }),
    shipmentNoticeUnread: (c?: BusinessContext) => ports.lock(async () => { const r = await shipmentNoticeRequest(c, '/unread-count'); try { return decodeNoticeUnread(r.value, noticeScope(c)); } catch { return malformed(); } }),
    markShipmentNoticeRead: (before: ShipmentNotice, c?: BusinessContext) => ports.lock(async () => { noticeId(before.id); const r = await shipmentNoticeRequest(c, '/' + before.id + '/read', 'POST'); try { return decodeNoticeRead(r.value, noticeScope(c), before); } catch { return malformed(); } }),
    readPilotTrackingReference: (id: string) => ports.lock(async () => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await pilotRead('shipments/' + id + '/tracking-reference'); return trackingReference(r.value); }),
    downloadPilotLabel: (id: string, station?: string) => ports.lock(() => privateLabel(id, station)),
    parseStationView: (value: unknown, station: string, shipment?: string) => stationView(value, station, shipment),
    parseCarrierStationView: (value: unknown, station: string, shipment?: string) => carrierStationView(value, station, shipment),
    listStations: () => ports.lock(async (): Promise<Station[]> => {const { value: v } = await stationRequest(undefined, '');if (!record(v) || !exact(v, ['stations', 'simulation']) || v.simulation !== true || !Array.isArray(v.stations) || !v.stations.length || v.stations.length > 3 || !v.stations.every(s => record(s) && exact(s, ['code', 'datasetVersion', 'assignmentVersion', 'permission', 'acceptanceEnabled']) && stationCode(s.code) && s.datasetVersion === 'ARGO-SIM-COVERAGE-1' && version(s.assignmentVersion) && s.permission === 'STATION_INTAKE' && s.acceptanceEnabled === true)) malformed();return v.stations as Station[]; }),
    lookupStationParcel: (station: string, barcode: string) => ports.lock(async () => {if (!/^AP-P-[a-f0-9]{32}$/.test(barcode)) throw new CustomerApiError('VALIDATION_FAILED');const r = await stationRequest(station, '/parcels/' + barcode);const v = stationView(r.value, station);if (!v.cargo.handling.parcels.some(p => p.barcode === barcode)) malformed();return v; }),
    readStationShipment: (station: string, shipment: string) => ports.lock(async () => {if (!uuid.test(shipment)) throw new CustomerApiError('VALIDATION_FAILED');const r = await stationRequest(station, '/shipments/' + shipment);return stationView(r.value, station, shipment); }),
    scanStationParcel: (station: string, barcode: string, key: string) => ports.lock(async () => {if (!/^AP-P-[a-f0-9]{32}$/.test(barcode)) throw new CustomerApiError('VALIDATION_FAILED');const r = await stationRequest(station, '/scans', 'POST', { barcode }, key);try {const scan = scanValue(r.value, station);if (scan.barcode !== barcode) malformed();return scan;} catch {throw unknown();} }),
    acceptStationShipment: (station: string, shipment: string, scanIds: string[], expectedVersion: number, key: string) => ports.lock(async () => {if (!uuid.test(shipment) || ![0, 1].includes(expectedVersion) || !scanIds.length || scanIds.length > 5 || scanIds.some(v => !uuid.test(v)) || new Set(scanIds).size !== scanIds.length) throw new CustomerApiError('VALIDATION_FAILED');const r = await stationRequest(station, '/shipments/' + shipment + '/acceptance', 'POST', { scanIds, inspection: 'MATCHED' }, key, '"i' + expectedVersion + '"');try {const v = stationView(r.value, station, shipment);if (v.cargo.handling.state !== 'AT_STATION' || r.response.headers.get('ETag') !== '"i1"') malformed();return v;} catch {throw unknown();} }),
    stationReceipt: (station: string, key: string) => ports.lock(async () => {if (!uuid.test(key)) throw new CustomerApiError('VALIDATION_FAILED');const { value: v } = await stationRequest(station, '/receipts/' + key);if (!record(v) || !exact(v, ['operation', 'targetId', 'shipmentId', 'outcome']) || !['SCAN', 'ACCEPT'].includes(String(v.operation)) || typeof v.targetId !== 'string' || !uuid.test(v.targetId) || typeof v.shipmentId !== 'string' || !uuid.test(v.shipmentId) || v.outcome !== 'COMMITTED') malformed();return v as { operation: 'SCAN' | 'ACCEPT'; targetId: string; shipmentId: string; outcome: 'COMMITTED' }; }),
    readPilotShipment: (id: string) => ports.lock(async () => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); const r = await pilotRead('shipments/' + id); const v = shipmentView(r.value); if (v.shipment.id !== id || r.response.headers.get('ETag') !== '"v1"') malformed(); return v; }),
    listPilotShipments: (page = 0, search = '', status = '') => ports.lock(async (): Promise<PilotShipmentPage> => { if (!Number.isSafeInteger(page) || page < 0 || search.length > 160 || status && !['WAITING_FOR_HANDOVER', 'AT_STATION'].includes(status)) throw new CustomerApiError('VALIDATION_FAILED'); const query = new URLSearchParams({ page: String(page), size: '20', ...(search ? { search } : {}), ...(status ? { status } : {}) }); const { value: v } = await pilotRead('shipments?' + query, 4 * 1024 * 1024); if (!record(v) || !exact(v, ['items', 'page', 'size', 'hasNext']) || !Array.isArray(v.items) || v.items.length > 20 || v.page !== page || v.size !== 20 || typeof v.hasNext !== 'boolean') malformed(); return { items: v.items.map(shipmentView), page, size: 20, hasNext: v.hasNext }; }),
    listPersonalManagement: (parameters: URLSearchParams) => ports.lock(async (): Promise<ManagementPage> => {
      const keys = new Set(['page', 'size', 'search', 'recipient', 'from', 'until', 'status', 'journey', 'handover', 'service', 'origin', 'destination', 'obligation', 'sort']);
      for (const [key] of parameters) if (!keys.has(key) || parameters.getAll(key).length !== 1) throw new CustomerApiError('VALIDATION_FAILED');
      const query = new URLSearchParams(parameters); query.set('view', 'management');
      const { value: v } = await pilotRead('shipments?' + query, 4 * 1024 * 1024);
      const count = (n: unknown): n is string => typeof n === 'string' && /^(0|[1-9][0-9]{0,19})$/.test(n);
      if (!record(v) || !exact(v, ['schemaVersion', 'generatedAt', 'timeZone', 'summary', 'total', 'page', 'size', 'hasNext', 'items']) || v.schemaVersion !== 'PERSONAL_MANAGEMENT_1' || v.timeZone !== 'Asia/Ho_Chi_Minh' || !text(v.generatedAt, 40) || !Number.isFinite(Date.parse(v.generatedAt)) || !record(v.summary) || !exact(v.summary, ['totalShipments', 'waitingForHandover', 'atStation']) || !Object.values(v.summary).every(count) || !count(v.total) || !Number.isSafeInteger(v.page) || v.page !== Number(parameters.get('page') ?? 0) || v.size !== 20 || typeof v.hasNext !== 'boolean' || !Array.isArray(v.items) || v.items.length > 20) malformed();
      const summary = v.summary as ManagementPage['summary'];
      if (BigInt(summary.waitingForHandover) + BigInt(summary.atStation) !== BigInt(summary.totalShipments) || BigInt(v.total as string) > BigInt(summary.totalShipments)) malformed();
      const selectedStatus = parameters.get('status');
      if (selectedStatus === 'AT_STATION' && v.total !== summary.atStation || selectedStatus === 'WAITING_FOR_HANDOVER' && v.total !== summary.waitingForHandover) malformed();
      const items = (v.items as unknown[]).map(item => { if (!record(item) || !exact(item, ['record', 'status']) || !isHandlingState(item.status)) malformed(); return { record: shipmentView(item.record), status: item.status }; });
      if (new Set(items.map(i => i.record.shipment.id)).size !== items.length || BigInt(items.length) > BigInt(v.total as string) || v.hasNext && items.length !== 20 || items.some(i => parameters.has('status') && i.status !== parameters.get('status'))) malformed();
      const offset = BigInt(v.page as number) * 20n, total = BigInt(v.total as string);
      if (BigInt(items.length) !== (total <= offset ? 0n : total - offset > 20n ? 20n : total - offset) || v.hasNext !== (offset + BigInt(items.length) < total)) malformed();
      return { ...v, summary, items } as ManagementPage;
    }),
    listShippingDrafts: (page = 0, search = '') => ports.lock(async (): Promise<ShippingDraftPage> => {
      if (!Number.isSafeInteger(page) || page < 0 || search.length > 160) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation, query = new URLSearchParams({ page: String(page), size: '20', ...(search ? { search } : {}) });
      const { value } = await request('customer/shipment-drafts?' + query, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken }, 4 * 1024 * 1024);
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (!record(value) || !exact(value, ['items', 'page', 'size', 'hasNext']) || !Array.isArray(value.items) || value.items.length > 20 || value.page !== page || value.size !== 20 || typeof value.hasNext !== 'boolean') malformed();
      return { items: value.items.map(shippingDraft), page, size: 20, hasNext: value.hasNext };
    }),
    readShippingDraft: (id: string) => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); await ensureAccess(); const current = generation;
      const { value, response } = await request('customer/shipment-drafts/' + id, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); const d = shippingDraft(value); if (d.id !== id || response.headers.get('ETag') !== '"v' + d.version + '"') malformed(); return d;
    }),
    createShippingDraft: (input: ShippingDraftInput, key: string) => ports.lock(() => draftWrite('', 'POST', input, key)),
    updateShippingDraft: (id: string, input: ShippingDraftInput, etag: string, key: string) => ports.lock(() => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); return draftWrite('/' + id, 'PUT', input, key, etag); }),
    archiveShippingDraft: (id: string, etag: string, key: string) => ports.lock(() => { if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); return draftWrite('/' + id + '/archive', 'POST', undefined, key, etag, true); }),
    shippingDraftReceipt: (operation: DraftOperation, key: string) => ports.lock(async () => {
      if (!uuid.test(key) || !['createShippingDraft', 'updateShippingDraft', 'archiveShippingDraft'].includes(operation)) throw new CustomerApiError('VALIDATION_FAILED'); await ensureAccess(); const current = generation;
      const { value } = await request('customer/shipment-draft-receipts/' + operation + '/' + key, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); if (!record(value) || !exact(value, ['operationId', 'targetId', 'outcome', 'version']) || value.operationId !== operation || typeof value.targetId !== 'string' || !uuid.test(value.targetId) || value.outcome !== 'COMMITTED' || !version(value.version)) malformed(); return { targetId: value.targetId, version: value.version };
    }),
    listAddresses: (page = 0, search = '', kind = '') => ports.lock(async (): Promise<AddressPage> => {
      if (!Number.isSafeInteger(page) || page < 0 || search.length > 160 || kind && !['SENDER', 'RECIPIENT'].includes(kind)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation, query = new URLSearchParams({ page: String(page), size: '20', ...(search ? { search } : {}), ...(kind ? { kind } : {}) });
      const { value } = await request('customer/addresses?' + query, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (!record(value) || !exact(value, ['items', 'page', 'size', 'hasNext']) || !Array.isArray(value.items) || value.items.length > 20 || value.page !== page || value.size !== 20 || typeof value.hasNext !== 'boolean') malformed();
      const items = value.items.map(personalAddress); if (new Set(items.map(item => item.id)).size !== items.length) malformed();
      return { items, page, size: 20, hasNext: value.hasNext };
    }),
    readAddress: (id: string) => ports.lock(async (): Promise<VersionedAddress> => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); await ensureAccess(); const current = generation;
      const { value, response } = await request('customer/addresses/' + id, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED'); return addressResponse(value, response, id);
    }),
    createAddress: (input: AddressInput, key: string) => ports.lock(async () => (await addressWrite('customer/addresses', 'POST', input, key))!),
    updateAddress: (id: string, input: AddressInput, etag: string, key: string) => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); return (await addressWrite('customer/addresses/' + id, 'PUT', input, key, etag))!;
    }),
    archiveAddress: (id: string, etag: string, key: string) => ports.lock(async () => {
      if (!uuid.test(id)) throw new CustomerApiError('VALIDATION_FAILED'); await addressWrite('customer/addresses/' + id + '/archive', 'POST', undefined, key, etag, true);
    }),
    addressReceipt: (operation: AddressOperation, key: string) => ports.lock(async () => {
      if (!uuid.test(key) || !['createPersonalAddress', 'updatePersonalAddress', 'archivePersonalAddress'].includes(operation)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation;
      const { value } = await request('customer/address-receipts/' + operation + '/' + key, 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (!record(value) || !exact(value, ['operationId', 'targetId', 'outcome', 'version']) || value.operationId !== operation || typeof value.targetId !== 'string' || !uuid.test(value.targetId) || value.outcome !== 'COMMITTED' || !version(value.version)) malformed();
      return { targetId: value.targetId, version: value.version };
    }),
    physicalReturnsEnabled: ports.physicalReturnsTest === true,
    returnHandoverPending: (returnId: string) => {
      const pending = physicalReturns.get(returnId);
      return pending?.owner.accountId === state.subject?.accountId ? structuredClone(pending) : undefined;
    },
    returnHandoverCurrent: (original: ReturnLookup) => {
      const input = structuredClone(original);
      return ports.lock(async () => {
      if (ports.physicalReturnsTest !== true) throw new CustomerApiError('ACTION_UNAVAILABLE');
      if (!validReturnLookup(input)) throw new CustomerApiError('VALIDATION_FAILED');
      if (physicalReturns.has(input.returnId)) throw new CustomerApiError('LOOKUP_REQUIRED');
      if (state.subject?.accountId !== input.accountId) throw new CustomerApiError('SESSION_CHANGED');
      await ensureAccess(); const current = generation, challenge = await csrf();
      if (current !== generation || state.subject?.accountId !== input.accountId) throw new CustomerApiError('SESSION_CHANGED');
      const { response, value } = await request('customer/returns/' + input.returnId + '/current', 'POST',
        JSON.stringify({ shipmentId: input.shipmentId }), { Authorization: 'Bearer ' + access!.accessToken, 'X-CSRF-Token': challenge });
      if (current !== generation || state.subject?.accountId !== input.accountId) throw new CustomerApiError('SESSION_CHANGED');
      if (response.status !== 200 || response.headers.get('Cache-Control') !== 'no-store') throw unknown();
      const result = parseReturnHandover(value, input, false);
      if (result.canCompleteHandover) throw unknown();
      return result;
      });
    },
    returnHandoverConfirm: (input: ReturnHandoverCommand) => physicalReturnWrite(input, false),
    returnHandoverReceipt: (input: ReturnHandoverCommand) => physicalReturnWrite(input, true),
    returnsEnabled: ports.returnsTest === true,
    returnLookup: (shipmentId: string) => {
      const command = returns.get(shipmentId);
      if (command?.accountId === state.subject?.accountId) return structuredClone(command);
    },
    returnAction: (operation: 'preview' | 'request' | 'receipt' | 'history', input: ReturnCommand) => {
      const command = structuredClone(input);
      command.parcelIds = [...command.parcelIds].sort();
      return ports.lock(async (): Promise<ReturnReceipt | 'CAN_REQUEST' | undefined> => {
        if (ports.returnsTest !== true) throw new CustomerApiError('ACTION_UNAVAILABLE');
        const { accountId, shipmentId, key, parcelIds, business } = command;
        const ids = [accountId, shipmentId, key, ...parcelIds, ...(business ? [business.organizationId, business.facilityId] : [])];
        if (!['preview', 'request', 'receipt', 'history'].includes(operation) || !parcelIds.length
            || new Set(parcelIds).size !== parcelIds.length || ids.some(id => !uuid.test(id) || id === '00000000-0000-0000-0000-000000000000'))
          throw new CustomerApiError('VALIDATION_FAILED');
        if (state.subject?.accountId !== accountId) throw new CustomerApiError('SESSION_CHANGED');
        const prior = returns.get(shipmentId);
        if (prior && (operation === 'request' || operation === 'receipt' && (prior.key !== key
            || prior.accountId !== accountId || prior.parcelIds.join() !== parcelIds.join()
            || prior.business?.organizationId !== business?.organizationId || prior.business?.facilityId !== business?.facilityId)))
          throw new CustomerApiError('LOOKUP_REQUIRED');
        await ensureAccess(); const current = generation, challenge = await csrf();
        if (current !== generation || state.subject?.accountId !== accountId || access?.accountId !== accountId)
          throw new CustomerApiError('SESSION_CHANGED');
        const body = { kind: 'RETURN', ...(operation === 'history' ? {} : { parcelIds }),
          ...(business ? { organizationId: business.organizationId, facilityId: business.facilityId } : {}) };
        if (operation === 'request') returns.set(shipmentId, command);
        const { response, value } = await request('customer/shipments/' + shipmentId + '/actions/' + operation, 'POST', JSON.stringify(body), {
          Authorization: 'Bearer ' + access.accessToken, 'X-CSRF-Token': challenge,
          ...(['request', 'receipt'].includes(operation) ? { 'Idempotency-Key': key } : {}),
        }).catch(error => {
          if (operation === 'request' && current === generation && error instanceof CustomerApiError && [400, 403, 404].includes(error.status))
            returns.delete(shipmentId);
          throw error;
        });
        if (current !== generation || state.subject?.accountId !== accountId) throw new CustomerApiError('SESSION_CHANGED');
        if (response.headers.get('Cache-Control') !== 'no-store') throw unknown();
        if (['receipt', 'history'].includes(operation) && response.status === 204) return undefined;
        if (response.status !== 200 || !record(value) || value.shipmentId !== shipmentId || !Array.isArray(value.parcelIds)
            || !value.parcelIds.length || new Set(value.parcelIds).size !== value.parcelIds.length
            || !value.parcelIds.every(id => typeof id === 'string' && parcelIds.includes(id))
            || operation !== 'history' && [...value.parcelIds].sort().join() !== parcelIds.join()) throw unknown();
        if (operation === 'preview') {
          if (!exact(value, ['shipmentId', 'parcelIds', 'state']) || value.state !== 'CAN_REQUEST') throw unknown();
          return 'CAN_REQUEST';
        }
        if (!exact(value, ['shipmentId', 'parcelIds', 'requestId', 'requestVersion', 'receiptId', 'recordedAt'])
            || typeof value.requestId !== 'string' || !uuid.test(value.requestId) || value.requestVersion !== 1
            || typeof value.receiptId !== 'string' || !uuid.test(value.receiptId)
            || [value.requestId, value.receiptId].includes('00000000-0000-0000-0000-000000000000')
            || !date(value.recordedAt) || !value.recordedAt.endsWith('Z')) throw unknown();
        return value as ReturnReceipt;
      });
    },
    preIntakeEnabled: ports.preIntakeTest === true,
    cancellationStatus: (shipmentId: string, organizationId?: string) => ports.lock(async (): Promise<CancellationReceipt | undefined> => {
      if (ports.preIntakeTest !== true) throw new CustomerApiError('ACTION_UNAVAILABLE');
      if (!uuid.test(shipmentId) || organizationId !== undefined && !uuid.test(organizationId)) throw new CustomerApiError('VALIDATION_FAILED');
      await ensureAccess(); const current = generation;
      const root = organizationId ? 'merchant-organizations/' + organizationId : 'customer';
      const { response, value } = await request(root + '/shipments/' + shipmentId + '/cancellation', 'GET', undefined, { Authorization: 'Bearer ' + access!.accessToken });
      if (current !== generation) throw new CustomerApiError('SESSION_CHANGED');
      if (response.headers.get('Cache-Control') !== 'no-store') malformed();
      if (response.status === 204) return undefined;
      if (response.status !== 200 || !record(value) || !exact(value, ['status', 'id', 'recordedAt']) || value.status !== 'CANCELLED'
          || typeof value.id !== 'string' || !uuid.test(value.id) || value.id === '00000000-0000-0000-0000-000000000000'
          || !date(value.recordedAt) || !value.recordedAt.endsWith('Z')) return malformed();
      return { id: value.id, recordedAt: value.recordedAt };
    }),
    cancellationLookup: (shipmentId: string) => {
      const command = cancellations.get(shipmentId);
      if (command && 'key' in command && command.accountId === state.subject?.accountId) return structuredClone(command);
    },
    cancellationConflict: (shipmentId: string) => {
      const prior = cancellations.get(shipmentId);
      return !!prior && 'conflict' in prior && prior.accountId === state.subject?.accountId;
    },
    cancellation: (operation: 'submit' | 'receipt', command: CancellationCommand) => {
      const { accountId, shipmentId, key } = command;
      const parcelIds = [...command.parcelIds].sort();
      const business = command.business && { ...command.business };
      return ports.lock(async (): Promise<CancellationReceipt | undefined> => {
        if (ports.preIntakeTest !== true) throw new CustomerApiError('ACTION_UNAVAILABLE');
        const ids = [accountId, shipmentId, key, ...parcelIds, ...(business ? [business.organizationId, business.facilityId] : [])];
        if (!['submit', 'receipt'].includes(operation) || ids.some(id => !uuid.test(id) || id === '00000000-0000-0000-0000-000000000000')
            || !parcelIds.length || new Set(parcelIds).size !== parcelIds.length) throw new CustomerApiError('VALIDATION_FAILED');
        if (state.subject?.accountId !== accountId) throw new CustomerApiError('SESSION_CHANGED');
        const prior = cancellations.get(shipmentId);
        if (prior && 'conflict' in prior) throw new CustomerApiError('SHIPMENT_CANCELLED', 409);
        if (prior && (operation === 'submit' || prior.key !== key || prior.accountId !== accountId
            || prior.business?.organizationId !== business?.organizationId || prior.business?.facilityId !== business?.facilityId
            || prior.parcelIds.join() !== parcelIds.join())) throw new CustomerApiError('LOOKUP_REQUIRED');
        await ensureAccess();
        const current = generation, challenge = await csrf();
        if (current !== generation || state.subject?.accountId !== accountId || access?.accountId !== accountId) throw new CustomerApiError('SESSION_CHANGED');
        const root = business ? 'merchant-organizations/' + business.organizationId : 'customer';
        const route = root + '/shipments/' + shipmentId + '/cancellation' + (operation === 'receipt' ? '/receipt' : '');
        const body = business ? { parcelIds, facilityId: business.facilityId } : { parcelIds };
        if (operation === 'submit') cancellations.set(shipmentId, { accountId, shipmentId, parcelIds, key, business });
        const { response, value } = await request(route, 'POST', JSON.stringify(body), {
          Authorization: 'Bearer ' + access.accessToken, 'X-CSRF-Token': challenge, 'Idempotency-Key': key,
        }).catch(error => {
          // A different command committed. Our key cannot recover its receipt.
          if (operation === 'submit' && current === generation && error instanceof CustomerApiError
              && error.status === 409 && error.code === 'SHIPMENT_CANCELLED')
            cancellations.set(shipmentId, { accountId, conflict: true });
          if (operation === 'submit' && current === generation && error instanceof CustomerApiError
              && ([403, 404].includes(error.status) || (error.status === 409 && error.code === 'CANCEL_NOT_ELIGIBLE')))
            cancellations.delete(shipmentId);
          throw error;
        });
        if (current !== generation || state.subject?.accountId !== accountId) throw new CustomerApiError('SESSION_CHANGED');
        if (response.headers.get('Cache-Control') !== 'no-store') throw unknown();
        if (operation === 'receipt' && response.status === 204) return undefined;
        if (response.status !== 200 || !record(value) || !exact(value, ['id', 'recordedAt'])
            || typeof value.id !== 'string' || !uuid.test(value.id) || value.id === '00000000-0000-0000-0000-000000000000'
            || !date(value.recordedAt) || !value.recordedAt.endsWith('Z')) throw unknown();
        return { id: value.id, recordedAt: value.recordedAt };
      });
    },
    dispose() { forget(); channel?.close(); listeners.clear(); },
  };
}
export const customerClient = createCustomerClient({
  fetch: (...args) => fetch(...args), lock: browserLock, now: () => Date.now(),
  preIntakeTest: import.meta.env?.VITE_PRE_INTAKE_TEST === 'true'
    && import.meta.env?.VITE_PORTAL_MODE === 'customer' && typeof window !== 'undefined'
    && window.location.protocol === 'https:' && ['127.0.0.1', 'localhost'].includes(window.location.hostname),
  physicalReturnsTest: import.meta.env?.VITE_RETURN_HANDOVER_ENABLED === 'true'
    && import.meta.env?.VITE_PORTAL_MODE === 'customer' && typeof window !== 'undefined'
    && window.location.protocol === 'https:' && ['127.0.0.1', 'localhost'].includes(window.location.hostname),
  returnsTest: import.meta.env?.VITE_CUSTOMER_RETURN_ENABLED === 'true'
    && import.meta.env?.VITE_PORTAL_MODE === 'customer' && typeof window !== 'undefined'
    && window.location.protocol === 'https:' && ['127.0.0.1', 'localhost'].includes(window.location.hostname),
});
