import type { APIResponse, BrowserContext, Page, Response } from '@playwright/test';
import { readFile, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';

const uuid = /^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/;
const ids = new Set(['id', 'accountId', 'actorId', 'creatorAccountId', 'organizationId', 'facilityId', 'shipmentId', 'parcelId', 'quoteId', 'draftId', 'preparationId', 'sourceAcceptanceId', 'targetId', 'requestId']);
const enums = new Set(['PERSONAL', 'BUSINESS', 'CONFIRMED', 'NOT_ACCEPTED', 'WAITING_FOR_HANDOVER', 'AT_STATION', 'UNPAID', 'COMMITTED', 'ACCEPT', 'SCAN', 'ACTIVE', 'APPROVED', 'SUBMITTED', 'CARRIER_ACCEPTED_AT_STATION', 'ROAD_STANDARD']);
const containers = new Set(['subject', 'quote', 'shipment', 'parcels', 'cargo', 'handling', 'events', 'scans', 'obligation', 'route', 'items']);
type Facts = Record<string, unknown>;

export function parcelIdFromS1Barcode(code: string): string {
  if (!/^AP-P-[a-f0-9]{32}$/.test(code)) throw new Error('S1_CANONICAL_PARCEL_BARCODE_REQUIRED');
  return code.slice(5).replace(/^(.{8})(.{4})(.{4})(.{4})(.{12})$/, '$1-$2-$3-$4-$5');
}

/** Only canonical test IDs, enums, counters and timestamps; never raw request/response data. */
export function safeS1Facts(value: unknown, depth = 0): Facts {
  if (!value || typeof value !== 'object' || Array.isArray(value) || depth > 6) return {};
  const out: Facts = {};
  for (const [key, item] of Object.entries(value)) {
    if (ids.has(key) && (item === null || typeof item === 'string' && uuid.test(item))) out[key] = item;
    else if (['state', 'ownerType', 'eventType', 'type', 'operation', 'outcome', 'bookingState', 'carrierState', 'serviceCode'].includes(key) && typeof item === 'string' && enums.has(item)) out[key] = item;
    else if (['version', 'parcelNumber', 'totalVnd', 'amountVnd', 'ttlSeconds'].includes(key) && typeof item === 'number' && Number.isSafeInteger(item) && item >= 0) out[key] = item;
    else if (['createdAt', 'expiresAt', 'occurredAt', 'scannedAt'].includes(key) && typeof item === 'string' && /^\d{4}-\d{2}-\d{2}T[0-9:.+-]+Z?$/.test(item)) out[key] = item;
    else if (['stationCode', 'originCode', 'destinationCode', 'dropOffCode'].includes(key) && typeof item === 'string' && /^SIM-[A-Z0-9-]{1,32}$/.test(item)) out[key] = item;
    else if (key === 'barcode' && typeof item === 'string' && /^AP-P-[a-f0-9]{32}$/.test(item)) out[key] = item;
    else if (containers.has(key)) out[key] = Array.isArray(item) ? item.slice(0, 20).map(v => safeS1Facts(v, depth + 1)) : safeS1Facts(item, depth + 1);
  }
  return out;
}

type HttpFact = { actor: string; method: string; path: string; status: number; at: string; operationKey?: string; facts?: Facts };
const watched = (path: string) => /^\/api\/v1\/(?:customer-auth\/(?:login|me)$|ops-auth\/(?:login|me)$|customer\/(?:shipments|shipment-drafts|shipping-quotes)(?:\/|$)|merchant-organizations\/[a-f0-9-]{36}\/(?:shipments|shipment-preparations)(?:\/|$)|ops\/sites(?:\/|$)|admin\/merchant-applications(?:\/|$)|merchant-applications(?:\/|$))/.test(path);

export function beginS1Evidence(audience: 'PERSONAL' | 'BUSINESS', directory: string) {
  const enabled = process.env.S1_REAL_ACCEPTANCE === 'true';
  const path = resolve(directory, 's1-real-' + audience.toLowerCase() + '-ui.json');
  const observed = resolve(directory, 's1-real-' + audience.toLowerCase() + '-db-observed.json');
  const tokens = new Map<string, string>();
  const pending = new Set<Promise<void>>();
  const data = { format: 'S1_REAL_SAME_BROWSER_V1', audience, status: 'RUNNING', startedAt: new Date().toISOString(), origin: process.env.S003_BROWSER_ORIGIN, testRunId: process.env.TASK_C_EXECUTION_ID, sourceSha: process.env.S1_SOURCE_SHA, frontendBuildSha: process.env.S1_FRONTEND_BUILD_SHA, backendBuildSha: process.env.S1_BACKEND_BUILD_SHA, testHarnessSha: process.env.S1_TEST_HARNESS_SHA, http: [] as HttpFact[], checkpoints: [] as { sequence: number; phase: string; data: Facts }[], steps: [] as { name: string; at: string; route?: string; facts: Facts }[] };
  let persistence = Promise.resolve();
  const save = () => { const text = JSON.stringify(data);persistence = persistence.then(() => writeFile(path, text));return persistence; };
  async function flush() { while (pending.size) await Promise.all([...pending]); }
  async function record(response: Response, actor: string) {
    const url = new URL(response.url());
    if (url.origin !== new URL(process.env.S003_BROWSER_ORIGIN!).origin || !watched(url.pathname) || data.http.length >= 400) return;
    const key = response.request().headers()['idempotency-key'];
    const entry: HttpFact = { actor, method: response.request().method(), path: url.pathname, status: response.status(), at: new Date().toISOString(), ...(key && uuid.test(key) ? { operationKey: key } : {}) };
    data.http.push(entry);
    const contentType = response.headers()['content-type'] ?? '';
    if (!contentType.includes('/json') && !contentType.includes('+json')) return;
    try {
      const value: unknown = await response.json();
      if (url.pathname.endsWith('/login') && value && typeof value === 'object' && 'accessToken' in value && typeof value.accessToken === 'string') tokens.set(actor, value.accessToken);
      entry.facts = safeS1Facts(value);
    } catch { /* Evidence cannot mask the original test; a mandatory checkpoint will reject missing facts. */ }
  }
  function attach(context: BrowserContext, actor: string) {
    if (!enabled) return;
    context.on('response', response => {
      const work = record(response, actor).then(save); pending.add(work); void work.finally(() => pending.delete(work));
    });
  }
  async function step(name: string, facts: Facts = {}, page?: Page) {
    if (!enabled) return;
    await flush();
    data.steps.push({ name, at: new Date().toISOString(), ...(page ? { route: new URL(page.url()).pathname } : {}), facts: safeS1Facts(facts) });
    await save();
  }
  async function checkpoint(phase: 'QUOTE_READY' | 'BOOKED_WAITING' | 'ACCEPTED' | 'UI_READBACK', expected: Facts) {
    if (!enabled) return undefined;
    await flush();
    if (Object.keys(expected).some(key => !['quoteId', 'shipmentId', 'operationKey', 'parcelIds', 'trackingEventIds', 'handlingState'].includes(key))) throw new Error('S1_CHECKPOINT_FIELD_NOT_ALLOWLISTED');
    for (const key of ['quoteId', 'shipmentId', 'operationKey']) if (key in expected && (typeof expected[key] !== 'string' || !uuid.test(expected[key] as string))) throw new Error('S1_TRACE_UUID_REQUIRED');
    if ('parcelIds' in expected && (!Array.isArray(expected.parcelIds) || expected.parcelIds.length !== 2 || !expected.parcelIds.every(v => typeof v === 'string' && uuid.test(v)))) throw new Error('S1_TRACE_EXACT_TWO_PARCELS_REQUIRED');
    if ('trackingEventIds' in expected && (!Array.isArray(expected.trackingEventIds) || expected.trackingEventIds.length !== 1 || !expected.trackingEventIds.every(v => typeof v === 'string' && uuid.test(v)))) throw new Error('S1_TRACE_EXACT_TRACKING_EVENT_REQUIRED');
    if ('handlingState' in expected && expected.handlingState !== 'AT_STATION') throw new Error('S1_PERSISTED_STATION_READBACK_REQUIRED');
    const sequence = data.checkpoints.length + 1;
    data.checkpoints.push({ sequence, phase, data: expected });
    await save();
    const end = Date.now() + 10000;
    while (Date.now() < end) {
      try {
        const ack = JSON.parse(await readFile(observed, 'utf8')) as { audience: string; checkpoints: { sequence: number; phase: string; snapshot: Facts }[] };
        const entry = ack.checkpoints.find(c => c.sequence === sequence && c.phase === phase);
        if (ack.audience === audience && entry) return entry.snapshot;
      } catch { /* Finite read-only observation wait; never resend a business command. */ }
      await new Promise<void>(done => setTimeout(done, 100));
    }
    throw new Error('S1_READ_ONLY_DB_CORRELATION_NOT_CAPTURED_' + phase);
  }
  async function acceptKey(actor: string) {
    if (!enabled) return '';
    await flush();
    const entry = data.http.findLast(h => h.actor === actor && h.method === 'POST' && h.path.endsWith('/acceptance') && h.status === 200);
    if (!entry?.operationKey) throw new Error('S1_ACTUAL_ACCEPT_OPERATION_KEY_REQUIRED');
    return entry.operationKey;
  }
  async function readReceipt(page: Page, actor: string) {
    if (!enabled) return undefined;
    await flush();
    const entry = data.http.findLast(h => h.actor === actor && h.method === 'POST' && h.path.endsWith('/acceptance') && h.status === 200);
    const token = tokens.get(actor);
    if (!entry?.operationKey || !token) throw new Error('S1_RECEIPT_AUTHORITY_REQUIRED');
    const endpoint = entry.path.replace(/\/shipments\/[a-f0-9-]{36}\/acceptance$/, '/receipts/' + entry.operationKey);
    const response: APIResponse = await page.request.get(endpoint, { headers: { Authorization: 'Bearer ' + token, Origin: new URL(process.env.S003_BROWSER_ORIGIN!).origin } });
    const facts = safeS1Facts(await response.json());
    data.http.push({ actor, method: 'GET', path: endpoint, status: response.status(), at: new Date().toISOString(), facts });
    if (response.status() !== 200 || facts.operation !== 'ACCEPT' || facts.outcome !== 'COMMITTED') throw new Error('S1_COMMITTED_RECEIPT_REQUIRED');
    await step('RECEIPT_READ', facts);
    return facts;
  }
  async function readbackFacts(actor: string, shipment: string) {
    await flush();
    let handling: Facts | undefined;
    for (const h of [...data.http].reverse()) {
      if (h.actor !== actor || h.method !== 'GET' || h.status !== 200) continue;
      if (h.path.endsWith('/shipments/' + shipment + '/handling')) handling = h.facts;
      // Business detail currently consumes the canonical management-list projection,
      // not the separate /handling endpoint. Match this journey's exact Shipment.
      else if (/^\/api\/v1\/merchant-organizations\/[a-f0-9-]{36}\/shipments$/.test(h.path) && Array.isArray(h.facts?.items)) {
        handling = h.facts.items.map(item => (item as Facts).handling as Facts).find(value => value?.shipmentId === shipment);
      }
      if (handling) break;
    }
    if (!handling || handling.shipmentId !== shipment || handling.state !== 'AT_STATION' || !Array.isArray(handling.events)) throw new Error('S1_ACTUAL_UI_HANDLING_RESPONSE_REQUIRED');
    return { handlingState: handling.state, trackingEventIds: handling.events.map(e => (e as Facts).id) };
  }
  async function finish(page: Page) {
    if (!enabled) return;
    await step('BROWSER_JOURNEY_COMPLETE', {}, page);data.status = 'BROWSER_JOURNEY_COMPLETE';tokens.clear();await save();
  }
  return { enabled, attach, step, checkpoint, acceptKey, readReceipt, readbackFacts, finish };
}
