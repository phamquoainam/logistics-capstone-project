import React from 'react';
import { act, fireEvent, render, waitFor } from '@testing-library/react-native';
import * as SecureStore from 'expo-secure-store';
import App from '../App';
import { CourierApiError, createCourierNativeApiClient, type CourierLinehaulTransportTrip, type CourierNativeApiClient } from '../src/platform/api/courierNativeApi';
import { ExpoCourierIncidentStore } from '../src/platform/secure-storage/courierIncidentStorage';
import { ExpoCourierLinehaulOperationStore } from '../src/platform/secure-storage/courierLinehaulOperationStorage';
import { CourierIncidentService } from '../src/features/incidents/courierIncidentService';
import { CourierIncidentPanel } from '../src/features/incidents/CourierIncidentPanel';
import { incidentReason, parseCourierIncidentHistory, parseCourierIncidentResult, type CourierIncidentResult } from '../src/features/incidents/courierLinehaulIncidents';
import type { CourierAuthSnapshot } from '../src/features/auth/courierAuthSession';

const mockSecure = new Map<string, string>();
jest.mock('expo-secure-store', () => ({ isAvailableAsync: jest.fn(async () => true), getItemAsync: jest.fn(async (key: string) => mockSecure.get(key) ?? null), setItemAsync: jest.fn(async (key: string, value: string) => { mockSecure.set(key, value); }), deleteItemAsync: jest.fn(async (key: string) => { mockSecure.delete(key); }), WHEN_UNLOCKED_THIS_DEVICE_ONLY: 'DEVICE_ONLY' }));
const ACCOUNT = '11111111-1111-4111-8111-111111111111', TRIP = '22222222-2222-4222-8222-222222222222';
const ASSIGNMENT = '33333333-3333-4333-8333-333333333333', MANIFEST = '44444444-4444-4444-8444-444444444444';
const ORIGIN = '55555555-5555-4555-8555-555555555555', DEST = '66666666-6666-4666-8666-666666666666';
const SEAL = '77777777-7777-4777-8777-777777777777', KEY = '88888888-8888-4888-8888-888888888888';
const REPORT = '99999999-9999-4999-8999-999999999999', OP = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';
const WHEN = '2026-12-08T03:00:00.123456789Z', REASON = 'Kiểm tra tình trạng phương tiện tại điểm dừng';
function trip(): CourierLinehaulTransportTrip {
  return { id: TRIP, code: `AP-T-${TRIP.replace(/-/g, '')}`, version: 4, state: 'IN_TRANSIT', manifestId: MANIFEST, manifestVersion: 1,
    route: { originSiteId: ORIGIN, originSiteVersion: 1, destinationSiteId: DEST, destinationSiteVersion: 1, destinationCode: 'DEST', linkId: OP, linkVersion: 1, datasetVersion: 'FIXTURE', serviceCode: 'STANDARD', originAreaCode: 'O', destinationAreaCode: 'D', effectiveFrom: WHEN, effectiveTo: null },
    assignment: { id: ASSIGNMENT, version: 2, driverId: ACCOUNT, driverDisplayName: 'Fixture Driver' }, seal: { id: SEAL, manifestVersion: 1, sealedAt: WHEN }, items: [{ parcelId: 'bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb', shipmentId: 'cccccccc-cccc-4ccc-8ccc-cccccccccccc', barcode: 'AP-P-bbbbbbbbbbbb4bbb8bbbbbbbbbbbbbbb' }], createdAt: WHEN, updatedAt: WHEN, provenance: 'LOCAL_TEST' };
}
const input = () => ({ assignmentId: ASSIGNMENT, assignmentVersion: 2, type: 'INCIDENT' as const, reason: REASON });
function result(): CourierIncidentResult {
  return { report: { schemaVersion: 'LINEHAUL_INCIDENT_REPORT_1', reportId: REPORT, tripId: TRIP, tripVersionAtReport: 4, assignmentId: ASSIGNMENT, assignmentVersion: 2, reportSequence: 3, type: 'INCIDENT', reason: REASON, declarationKind: 'DRIVER_REPORTED', reporterAccountId: ACCOUNT, reportedAt: WHEN,
    evidence: { manifestId: MANIFEST, manifestVersion: 1, sealId: SEAL, lifecycleState: 'IN_TRANSIT', handoverId: OP, departureEventId: ORIGIN, arrivalEventId: null }, handlingPolicyStatus: 'NOT_CONFIGURED' },
  receipt: { operationId: OP, targetId: REPORT, operation: 'LINEHAUL_INCIDENT_REPORT', committedVersion: 1, outcome: 'COMMITTED', replayed: false } };
}
const binding = { tripId: TRIP, assignmentId: ASSIGNMENT, assignmentVersion: 2, accountId: ACCOUNT };
function fixture() {
  let snapshot: CourierAuthSnapshot = { status: 'AUTHENTICATED', accountId: ACCOUNT, subject: { accountId: ACCOUNT, displayName: 'Fixture Driver', securityVersion: 1 }, sites: [ORIGIN, DEST].map((id, index) => ({ id, code: index ? 'DEST' : 'ORIGIN', name: index ? 'Destination' : 'Origin', type: 'STATION', version: 1 })), notice: null };
  const listeners = new Set<(value: CourierAuthSnapshot) => void>();
  const session = { getSnapshot: () => snapshot, subscribe: (fn: (value: CourierAuthSnapshot) => void) => { listeners.add(fn); return () => { listeners.delete(fn); }; }, runAuthenticated: async <T,>(work: (token: string) => Promise<T>) => work('native-fixture') };
  let reports: CourierIncidentResult['report'][] = [];
  const store = new ExpoCourierIncidentStore(), currentTrip = trip(), key = jest.fn(() => KEY);
  const api = { origin: 'https://localhost:5443',
    reportCourierIncident: jest.fn(async () => { expect((await store.getPending())?.originalKey).toBe(KEY); reports = [result().report]; return result(); }),
    getCourierIncidentCommand: jest.fn(async () => ({ ...result(), receipt: { ...result().receipt, replayed: true } })),
    getCourierIncidentHistory: jest.fn(async () => ({ schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1' as const, tripId: TRIP, items: reports, total: reports.length, nextAfterSequence: null })),
    getCourierTransportWorkspace: jest.fn(async () => ({ workspace: { schemaVersion: 'LINEHAUL_TRANSPORT_1' as const, trip: currentTrip, handoverId: OP, departure: { id: ORIGIN, operation: 'DEPART' as const, tripVersion: 4, occurredAt: WHEN, handoverId: OP, departureEventId: null }, arrival: null, courierHeldParcelIds: currentTrip.items.map(item => item.parcelId), canDepart: false, canArrive: true }, etag: `"i${currentTrip.version}"` })),
  };
  const build = () => new CourierIncidentService(api as unknown as CourierNativeApiClient, session, store, api.origin, key);
  return { api, store, trip: currentTrip, session, key, build, service: build(), set: (value: CourierAuthSnapshot) => { snapshot = value; listeners.forEach(fn => fn(value)); } };
}
beforeEach(() => { mockSecure.clear(); jest.clearAllMocks(); });

it('decodes report receipts independently from a later Trip version and accepts bounded history sequence gaps', () => {
  expect(parseCourierIncidentResult(result(), KEY, binding, { tripVersion: 4, input: input() }).receipt.committedVersion).toBe(1);
  const next = { ...result().report, reportId: DEST, reportSequence: 9 };
  expect(parseCourierIncidentHistory({ schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1', tripId: TRIP, items: [result().report, next], total: 2, nextAfterSequence: null }, TRIP, 25, undefined, binding).items).toHaveLength(2);
  for (const bad of [{ ...result(), workspace: {} }, { ...result(), report: { ...result().report, actorId: ACCOUNT } }, { ...result(), report: { ...result().report, assignmentId: ORIGIN } }, { ...result(), receipt: { ...result().receipt, committedVersion: 4 } }, { ...result(), receipt: { ...result().receipt, targetId: TRIP } }, { ...result(), receipt: { ...result().receipt, operationId: KEY } }, { ...result(), receipt: { ...result().receipt, operationId: REPORT } }]) expect(() => parseCourierIncidentResult(bad, KEY, binding)).toThrow();
});
it('validates explicit Unicode codepoint-bounded reasons and rejects invalid source-empty/private/mixed histories', () => {
  expect(incidentReason('😀'.repeat(1000))).toBe(true);
  for (const reason of ['', ' reason', 'reason ', 'a\nb', 'a\u007fb', '\ud800', '😀'.repeat(1001)]) expect(incidentReason(reason)).toBe(false);
  for (const items of [[result().report, result().report], [{ ...result().report, reporterAccountId: DEST }], [{ ...result().report, handlingPolicyStatus: 'ACKNOWLEDGED' }]]) expect(() => parseCourierIncidentHistory({ schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1', tripId: TRIP, items, total: 2, nextAfterSequence: null }, TRIP, 25, undefined, binding)).toThrow();
  expect(() => parseCourierIncidentHistory({ schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1', tripId: TRIP, items: [], total: 1, nextAfterSequence: null }, TRIP, 25)).toThrow();
});
it('uses the existing native HTTPS transport with exact four-field body/original key/iN and closed GET queries', async () => {
  const fetcher = jest.fn(async () => new Response(JSON.stringify(result()), { status: 201 }));
  const api = createCourierNativeApiClient({ baseUrl: 'https://localhost:5443', fetchImpl: fetcher as typeof fetch });
  await api.reportCourierIncident!('native-fixture', TRIP, KEY, 4, input());
  const [url, request] = fetcher.mock.calls[0] as unknown as [string, RequestInit];
  expect(url).toBe(`https://localhost:5443/api/v1/courier/trips/${TRIP}/incidents`);
  expect(request).toMatchObject({ method: 'POST', credentials: 'omit', headers: { Authorization: 'Bearer native-fixture', 'Idempotency-Key': KEY, 'If-Match': '"i4"', 'Cache-Control': 'no-store' } });
  expect(JSON.parse(request.body as string)).toEqual(input()); expect(request.headers).not.toHaveProperty('Cookie');
  fetcher.mockImplementationOnce(async () => new Response(JSON.stringify({ schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1', tripId: TRIP, items: [], total: 0, nextAfterSequence: null }), { status: 200 }));
  await api.getCourierIncidentHistory!('native-fixture', TRIP, { afterSequence: 9, limit: 10 });
  expect((fetcher.mock.calls[1] as unknown as [string])[0]).toBe(`https://localhost:5443/api/v1/courier/trips/${TRIP}/incidents?limit=10&afterSequence=9`);
  fetcher.mockImplementationOnce(async () => new Response(JSON.stringify(result()), { status: 200 }));
  await api.getCourierIncidentCommand!('native-fixture', KEY);
  expect((fetcher.mock.calls[2] as unknown as [string])[0]).toBe(`https://localhost:5443/api/v1/courier/incident-commands/${KEY}`);
  await expect(api.reportCourierIncident!('native', TRIP, KEY, 4, { ...input(), reportedAt: WHEN } as never)).rejects.toMatchObject({ status: 400 });
  await expect(api.getCourierIncidentHistory!('native', '../foreign', { limit: 0 })).rejects.toMatchObject({ status: 400 });
  expect(fetcher).toHaveBeenCalledTimes(3);
});
it('preserves unavailable failures and rejects malformed successful API results', async () => {
  const fetcher = jest.fn(async () => new Response(JSON.stringify({ code: 'TRANSFER_UNAVAILABLE' }), { status: 503 }));
  const api = createCourierNativeApiClient({ baseUrl: 'https://localhost:5443', fetchImpl: fetcher as typeof fetch });
  await expect(api.getCourierIncidentHistory!('native', TRIP)).rejects.toMatchObject({ status: 503 });
  fetcher.mockImplementationOnce(async () => new Response(JSON.stringify({ ...result(), receipt: { ...result().receipt, targetId: TRIP } }), { status: 201 }));
  await expect(api.reportCourierIncident!('native', TRIP, KEY, 4, input())).rejects.toMatchObject({ status: 502 });
});
it('persists the exact incident intent before POST and preserves the old linehaul journal under its original key', async () => {
  const f = fixture(), transport = new ExpoCourierLinehaulOperationStore();
  const prior = { kind: 'ARRIVE' as const, accountId: ACCOUNT, tripId: TRIP, idempotencyKey: DEST, etag: '"i4"', body: {} };
  await transport.setPending(prior);
  const before = JSON.stringify(f.trip);
  await f.service.report(f.trip, 'INCIDENT', REASON);
  expect(await f.store.getPending()).toBeNull(); expect(await transport.getPending()).toEqual(prior);
  expect(f.api.reportCourierIncident).toHaveBeenCalledWith('native-fixture', TRIP, KEY, 4, input());
  expect(JSON.stringify(f.trip)).toBe(before); expect(f.key).toHaveBeenCalledTimes(1);
  expect(SecureStore.setItemAsync).toHaveBeenCalledWith('argopost.courier.linehaul.incident.pending.v1', expect.any(String), { keychainAccessible: 'DEVICE_ONLY' });
  f.service.dispose();
});
it('recovers a lost report response after restart and legitimate Trip advance without downgrading Trip or posting again', async () => {
  const f = fixture(); f.api.reportCourierIncident.mockRejectedValueOnce(new Error('reply lost'));
  await expect(f.service.report(f.trip, 'INCIDENT', REASON)).rejects.toThrow('reply lost');
  const original = await f.store.getPending(); f.service.dispose(); f.trip.version = 5; f.trip.state = 'ARRIVED';
  const restored = f.build(), read = await restored.reconcile(f.trip);
  expect(read.report.tripVersionAtReport).toBe(4); expect(f.trip.version).toBe(5); expect(f.trip.state).toBe('ARRIVED');
  expect(read.receipt.committedVersion).toBe(1); expect(original?.input.assignmentVersion).toBe(2);
  expect(f.api.getCourierIncidentCommand).toHaveBeenCalledWith('native-fixture', KEY); expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1);
  expect(await f.store.getPending()).toBeNull(); restored.dispose();
});
it('recovers an original after authorized re-admission at a newer security version using only the fresh Native session', async () => {
  const f = fixture(); f.api.reportCourierIncident.mockRejectedValueOnce(new Error('reply lost'));
  await expect(f.service.report(f.trip, 'INCIDENT', REASON)).rejects.toThrow('reply lost');
  const original = await f.store.getPending(); expect(original?.securityVersion).toBe(1); f.service.dispose();
  const previous = f.session.getSnapshot(); f.set({ ...previous, status: 'UNAUTHENTICATED' });
  f.set({ ...previous, subject: { ...previous.subject!, securityVersion: 2 } });
  f.session.runAuthenticated = async <T,>(work: (token: string) => Promise<T>) => work('fresh-current-native');
  const restored = f.build();
  expect((await restored.reconcile(f.trip)).report.reportId).toBe(REPORT);
  expect(f.api.getCourierIncidentCommand).toHaveBeenCalledWith('fresh-current-native', KEY);
  expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1); expect(await f.store.getPending()).toBeNull(); restored.dispose();
});
it('explicit retry reconciles first and repeats only the identical original after current authority verification', async () => {
  const f = fixture(); f.api.reportCourierIncident.mockRejectedValueOnce(new Error('request lost'));
  await expect(f.service.report(f.trip, 'INCIDENT', REASON)).rejects.toThrow(); const first = f.api.reportCourierIncident.mock.calls[0];
  f.api.getCourierIncidentCommand.mockRejectedValueOnce(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  await f.service.retry(f.trip);
  expect(f.api.reportCourierIncident.mock.calls[1]).toEqual(first); expect(f.api.getCourierTransportWorkspace).toHaveBeenCalledTimes(1); expect(f.api.getCourierIncidentHistory).toHaveBeenCalledTimes(1);
  expect(f.key).toHaveBeenCalledTimes(1); expect(await f.store.getPending()).toBeNull(); f.service.dispose();
});
it.each([409, 412])('keeps the immutable original after %i and denies changed intent or a fresh key', async status => {
  const f = fixture(); f.api.reportCourierIncident.mockRejectedValueOnce(new CourierApiError({ status, code: status === 409 ? 'IDEMPOTENCY_CONFLICT' : 'PRECONDITION_STALE' }));
  await expect(f.service.report(f.trip, 'INCIDENT', REASON)).rejects.toMatchObject({ status }); const original = await f.store.getPending();
  await expect(f.service.report(f.trip, 'DELAY', 'Changed reason')).rejects.toThrow('INCIDENT_PENDING_MUST_BE_RECOVERED');
  f.api.getCourierIncidentCommand.mockRejectedValueOnce(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  await expect(f.service.reconcile(f.trip)).rejects.toMatchObject({ status: 404 });
  expect(await f.store.getPending()).toEqual(original); expect(f.key).toHaveBeenCalledTimes(1); expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1); f.service.dispose();
});
it('does zero POST when protected storage fails and keeps an unavailable original unreplayed', async () => {
  const f = fixture(); jest.mocked(SecureStore.setItemAsync).mockRejectedValueOnce(new Error('platform rejected protected value'));
  await expect(f.service.report(f.trip, 'INCIDENT', REASON)).rejects.toThrow('INCIDENT_SECURE_STORAGE_WRITE_FAILED'); expect(f.api.reportCourierIncident).not.toHaveBeenCalled();
  f.api.reportCourierIncident.mockRejectedValueOnce(new Error('lost'));
  await expect(f.service.report(f.trip, 'INCIDENT', REASON)).rejects.toThrow(); const original = await f.store.getPending();
  f.api.getCourierIncidentCommand.mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'TRANSFER_UNAVAILABLE' }));
  await expect(f.service.retry(f.trip)).rejects.toMatchObject({ status: 503 });
  expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1); expect(await f.store.getPending()).toEqual(original); f.service.dispose();
});
it('retains ambiguous intent on a malformed receipt and on unavailable authority before a 404 retry', async () => {
  const f = fixture(); f.api.reportCourierIncident.mockResolvedValueOnce({ ...result(), receipt: { ...result().receipt, targetId: TRIP } });
  await expect(f.service.report(f.trip, 'INCIDENT', REASON)).rejects.toMatchObject({ status: 502 }); const original = await f.store.getPending();
  f.api.getCourierIncidentCommand.mockRejectedValueOnce(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
  f.api.getCourierIncidentHistory.mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'TRANSFER_UNAVAILABLE' }));
  await expect(f.service.retry(f.trip)).rejects.toMatchObject({ status: 503 }); expect(await f.store.getPending()).toEqual(original);
  expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1); f.service.dispose();
});
it('retains the original on late logout/relogin and denies foreign contexts or revoked current authority', async () => {
  const f = fixture(); let finish!: (value: CourierIncidentResult) => void;
  f.api.reportCourierIncident.mockImplementationOnce(() => new Promise(done => { finish = done; }));
  const sent = f.service.report(f.trip, 'INCIDENT', REASON);
  await waitFor(() => expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1)); const original = await f.store.getPending();
  const same = f.session.getSnapshot(); f.set({ ...same, status: 'UNAUTHENTICATED' }); f.set(same); finish(result());
  await expect(sent).rejects.toMatchObject({ code: 'SESSION_CHANGED' }); expect(await f.store.getPending()).toEqual(original);
  await expect(f.service.pending({ ...f.trip, assignment: { ...f.trip.assignment, id: DEST, version: 3 } })).rejects.toThrow('INCIDENT_PENDING_OTHER_CONTEXT');
  f.set({ ...same, subject: { ...same.subject!, securityVersion: 2 } });
  f.api.getCourierIncidentCommand.mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'AUTHORITY_REQUIRED' }));
  await expect(f.service.reconcile(f.trip)).rejects.toMatchObject({ status: 403 }); expect(await f.store.getPending()).toEqual(original); f.set(same);
  const foreign = new CourierIncidentService({ ...f.api, origin: 'https://localhost:19443' } as unknown as CourierNativeApiClient, f.session, f.store, 'https://localhost:19443');
  await expect(foreign.pending(f.trip)).rejects.toThrow('INCIDENT_PENDING_OTHER_CONTEXT'); expect(await f.store.getPending()).toEqual(original); foreign.dispose(); f.service.dispose();
});
it('requires current own Driver and both Sites, and rejects source-missing providers without synthetic empty history', async () => {
  const f = fixture(); await expect(f.service.history({ ...f.trip, assignment: { ...f.trip.assignment, driverId: DEST } })).rejects.toMatchObject({ status: 403 });
  f.set({ ...f.session.getSnapshot(), sites: f.session.getSnapshot().sites.slice(0, 1) });
  await expect(f.service.history(f.trip)).rejects.toMatchObject({ status: 403 }); expect(f.api.getCourierIncidentHistory).not.toHaveBeenCalled(); f.service.dispose();
  const g = fixture(), absent = new CourierIncidentService({} as CourierNativeApiClient, g.session, g.store, 'https://localhost:5443');
  await expect(absent.history(g.trip)).rejects.toMatchObject({ status: 503 }); absent.dispose(); g.service.dispose();
});
it('rejects a foreign Manifest or Seal in own-trip history and serializes rapid report submissions', async () => {
  const f = fixture();
  f.api.getCourierIncidentHistory.mockResolvedValueOnce({ schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1', tripId: TRIP, total: 1, nextAfterSequence: null, items: [{ ...result().report, evidence: { ...result().report.evidence, sealId: DEST } }] });
  await expect(f.service.history(f.trip)).rejects.toMatchObject({ status: 502 });
  const outcomes = await Promise.allSettled([f.service.report(f.trip, 'INCIDENT', REASON), f.service.report(f.trip, 'INCIDENT', REASON)]);
  expect(outcomes.filter(value => value.status === 'fulfilled')).toHaveLength(1);
  expect(outcomes.find(value => value.status === 'rejected')).toMatchObject({ reason: { message: 'INCIDENT_BUSY' } });
  expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1); expect(f.key).toHaveBeenCalledTimes(1); f.service.dispose();
});
it('renders source unavailable separately from checked empty and requires an explicit declaration before a UI write', async () => {
  const f = fixture(); f.api.getCourierIncidentHistory.mockRejectedValueOnce(new CourierApiError({ status: 503, code: 'TRANSFER_UNAVAILABLE' }));
  const screen = await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>);
  await screen.findByRole('alert'); expect(screen.queryByTestId('incident-history-empty')).toBeNull(); expect(screen.queryByTestId('incident-submit')).toBeNull();
  await fireEvent.press(screen.getByText('Làm mới báo cáo chuyến')); await screen.findByTestId('incident-history-empty');
  expect(screen.getByTestId('incident-submit')).toBeDisabled(); expect(f.api.reportCourierIncident).not.toHaveBeenCalled();
  await fireEvent.press(screen.getByRole('radio', { name: '○ Báo sự cố' }));
  await fireEvent.changeText(screen.getByTestId('incident-reason'), 'a\nb');
  expect(screen.getByTestId('incident-reason-error')).toBeOnTheScreen(); expect(screen.getByTestId('incident-submit')).toBeDisabled(); expect(f.api.reportCourierIncident).not.toHaveBeenCalled();
  await fireEvent.changeText(screen.getByTestId('incident-reason'), REASON);
  await fireEvent.press(screen.getByTestId('incident-submit'));
  await waitFor(() => expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1)); await screen.findByText(`Mã báo cáo: ${REPORT}`);
  expect(screen.getByTestId('incident-reason')).toHaveProp('value', ''); expect(f.trip.version).toBe(4); f.service.dispose();
});
it('clears private form/history on assignment switch and ignores a late old history response', async () => {
  const f = fixture(); const screen = await render(<CourierIncidentPanel service={f.service} trip={f.trip}/>); await screen.findByTestId('incident-history-empty');
  await fireEvent.changeText(screen.getByTestId('incident-reason'), REASON);
  let resolve!: (value: Awaited<ReturnType<typeof f.api.getCourierIncidentHistory>>) => void;
  f.api.getCourierIncidentHistory.mockImplementationOnce(() => new Promise(done => { resolve = done; }));
  await fireEvent.press(screen.getByText('Làm mới báo cáo chuyến'));
  const next = { ...f.trip, assignment: { ...f.trip.assignment, id: DEST, version: 3 } };
  await act(async () => { await screen.rerender(<CourierIncidentPanel service={f.service} trip={next}/>); resolve({ schemaVersion: 'LINEHAUL_INCIDENT_HISTORY_1', tripId: TRIP, items: [result().report], total: 1, nextAfterSequence: null }); });
  await waitFor(() => expect(screen.queryByTestId('incident-loading')).toBeNull()); expect(screen.queryByText(REASON)).toBeNull(); expect(screen.getByTestId('incident-reason')).toHaveProp('value', ''); f.service.dispose();
});
it('registers the report form through actual App login and Transport navigation without replacing Transport state', async () => {
  const f = fixture(); const api = { ...f.api, login: jest.fn(async () => ({ accountId: ACCOUNT, accessToken: 'native-fixture', refreshToken: 'fixture-refresh', expiresAt: '2027-01-01T00:00:00Z', absoluteExpiresAt: '2027-01-01T08:00:00Z' })), getMe: jest.fn(async () => f.session.getSnapshot().subject), getSites: jest.fn(async () => ({ items: f.session.getSnapshot().sites })), getCourierDeliveryAssignments: jest.fn(async () => ({ items: [], nextAfter: null })), getCourierTransportTrips: jest.fn(async () => ({ items: [{ ...f.trip, sealId: SEAL, itemCount: f.trip.items.length }], total: 1, nextAfter: null })) };
  const screen = await render(<App api={api as unknown as CourierNativeApiClient} tokenStore={{ origin: api.origin, getRefreshToken: async () => null, setRefreshToken: async () => undefined, clearRefreshToken: async () => undefined }} linehaulOperationStore={{ getPending: async () => null, setPending: async () => undefined, clearPending: async () => undefined }} incidentStore={f.store}/>);
  await fireEvent.changeText(await screen.findByTestId('courier-email-input'), 'driver@example.test'); await fireEvent.changeText(screen.getByTestId('courier-password-input'), 'fixture-password'); await fireEvent.press(screen.getByTestId('courier-primary-submit'));
  await fireEvent.press(await screen.findByTestId('tab-transport'));
  await screen.findByTestId('courier-linehaul-incidents'); await screen.findByTestId('incident-history-empty');
  expect(screen.getByTestId('transport-state')).toHaveTextContent('Trạng thái: IN_TRANSIT'); expect(screen.queryByText('Xác nhận đã giao kiện')).toBeNull();
  f.service.dispose();
});

it('rejects non-scalar lifecycle facts without clearing the original incident intent', async () => {
  const f = fixture(), originalResult = result();
  f.api.reportCourierIncident.mockResolvedValueOnce({ ...originalResult, report: { ...originalResult.report,
    evidence: { ...originalResult.report.evidence, lifecycleState: ['IN_TRANSIT'] as unknown as CourierIncidentResult['report']['evidence']['lifecycleState'] } } });
  const [outcome] = await Promise.allSettled([f.service.report(f.trip, 'INCIDENT', REASON)]);
  const original = await f.store.getPending();
  expect({ rejected: outcome.status === 'rejected', originalPreserved: original?.originalKey === KEY }).toEqual({ rejected: true, originalPreserved: true });
  expect(outcome).toMatchObject({ status: 'rejected', reason: { status: 502, code: 'INVALID_RESPONSE' } });
  expect(original).toMatchObject({ originalKey: KEY, tripVersion: 4, input: input() });
  expect(f.api.reportCourierIncident).toHaveBeenCalledTimes(1); expect(f.key).toHaveBeenCalledTimes(1);
  f.service.dispose();
});
