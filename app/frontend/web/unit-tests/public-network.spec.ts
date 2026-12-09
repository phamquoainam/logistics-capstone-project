import { test, expect } from '@playwright/test';
import { createPublicNetworkClient, parsePublicDecision, parsePublicStations } from '../src/customer/public-network';

const id = '10000000-0000-4000-8000-000000000001';
const decision = { available: false, quoteEligible: false, reasonCode: 'NOT_COVERED', datasetVersion: null, serviceCode: 'ROAD_STANDARD', originSiteId: null, destinationSiteId: null, linkId: null, linkVersion: null };
const headers = { 'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Referrer-Policy': 'no-referrer', 'X-Request-Id': id };

test('anonymous lookup omits credentials and permits only its fixed GET surface', async () => {
  const calls: { path: string; init?: RequestInit }[] = [];
  const client = createPublicNetworkClient({ protocol: () => 'https:', fetch: async (url, init) => { calls.push({ path: String(url), init });return Response.json(decision, { headers }); } });
  expect(await client.coverage('SIM-A1', 'SIM-B1', 'ROAD_STANDARD')).toEqual(decision);
  expect(calls).toHaveLength(1);expect(calls[0].path).toBe('/api/v1/public/network/coverage?fromAreaCode=SIM-A1&toAreaCode=SIM-B1&serviceCode=ROAD_STANDARD');
  expect(calls[0].init).toMatchObject({ method: 'GET', credentials: 'omit', mode: 'same-origin', cache: 'no-store', redirect: 'error', referrerPolicy: 'no-referrer' });
  expect(calls[0].init?.headers).toBeUndefined();expect(calls[0].init?.body).toBeUndefined();
  expect(() => client.coverage('../admin', 'SIM-B1', 'ROAD_STANDARD')).toThrow();expect(calls).toHaveLength(1);
});

test('source failure stays unavailable and is never retried or parsed as no coverage', async () => {
  let calls = 0;const client = createPublicNetworkClient({ protocol: () => 'https:', fetch: async () => { calls++;return Response.json({ code: 'SOURCE_UNAVAILABLE' }, { status: 503 }); } });
  await expect(client.coverage('SIM-A1', 'SIM-B1', 'ROAD_STANDARD')).rejects.toMatchObject({ code: 'SOURCE_UNAVAILABLE' });expect(calls).toBe(1);
});

test('public reads reject private fields, contradictory eligibility and unsigned metadata', async () => {
  for (const value of [{ ...decision, quoteEligible: true }, { ...decision, reasonCode: 'AVAILABLE' }, { ...decision, actorEmail: 'synthetic@example.invalid' }, { ...decision, serviceCode: 'OTHER' }]) expect(() => parsePublicDecision(value, 'ROAD_STANDARD')).toThrow();
  const client = createPublicNetworkClient({ protocol: () => 'https:', fetch: async () => Response.json(decision, { headers: { ...headers, 'Cache-Control': 'public' } }) });
  await expect(client.coverage('SIM-A1', 'SIM-B1', 'ROAD_STANDARD')).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
  const insecure = createPublicNetworkClient({ protocol: () => 'http:', fetch: async () => { throw Error('transport must not run'); } });
  await expect(insecure.stations('', '')).rejects.toMatchObject({ code: 'HTTPS_REQUIRED' });
});

test('station projection rejects private fields, invalid coordinates and cursor regressions', () => {
  const station = { id, code: 'TEST-SITE', name: 'Synthetic Station', type: 'STATION', locationText: 'Synthetic location', areaCode: 'SIM-A1', latitude: null, longitude: null, timezone: 'Asia/Ho_Chi_Minh', operatingHours: { MON: ['08:00-17:00'] }, effectiveFrom: '2026-12-02T00:00:00Z', effectiveTo: null, provenance: 'LOCAL_TEST' };
  expect(parsePublicStations({ items: [station], nextCursor: null }).items).toHaveLength(1);
  for (const row of [{ ...station, actorId: id }, { ...station, latitude: 91, longitude: 1 }, { ...station, operatingHours: { MON: ['25:00-26:00'] } }]) expect(() => parsePublicStations({ items: [row], nextCursor: null })).toThrow();
  expect(() => parsePublicStations({ items: [station], nextCursor: id })).toThrow();expect(() => parsePublicStations({ items: [station], nextCursor: null }, id)).toThrow();
});
