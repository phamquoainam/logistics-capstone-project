import { closeSync, openSync, writeSync } from 'node:fs';
import { resolve } from 'node:path';
import type { Page, Request, Response } from '@playwright/test';

const stages = new Set(['START', 'SITE_CREATE', 'SITE_FORM', 'SITE_CONTACT', 'SITE_METADATA', 'SITE_SAVE', 'SITE_TEAM', 'SITE_BOOKING', 'SITE_QUOTE', 'SITE_PARCELS', 'SITE_MANAGEMENT', 'SITE_FINANCE', 'MERCHANT_TOOLS_QUOTE', 'MERCHANT_TOOLS_LOOKUP', 'ORGANIZATION_SUPPORT_HUB', 'ORGANIZATION_TEAM_SELF', 'ORGANIZATION_TEAM_INVITATION', 'MERCHANT_TOOLS_LABELS', 'PREPARATION', 'HANDOVER', 'DONE', 'CLEANUP']);
const results = new Set(['passed', 'failed', 'timedOut', 'skipped', 'interrupted']);
const methods = new Set(['GET', 'POST', 'PATCH', 'PUT', 'DELETE']);
const kinds = new Set(['QUOTE', 'BOOKING', 'HANDOVER', 'FACILITY', 'PREPARATION', 'PDF', 'OTHER_API', 'SITES', 'ASSIGNMENTS', 'ELIGIBILITY', 'CANDIDATES', 'INTAKE_RECEIPT', 'INTAKE_HISTORY', 'OPS_CHALLENGE', 'OPS_LOGIN', 'OPS_SUBJECT']);
export function facilityRequestKind(rawUrl: string): string | undefined {
  try {
    const path = new URL(rawUrl).pathname;
    if (!path.startsWith('/api/')) return;
    if (/\/(?:labels|pdf)(?:\/|$)/.test(path)) return 'PDF';
    if (/handover/.test(path)) return 'HANDOVER';
    if (/shipping-quotes|\/quote(?:\/|$)/.test(path)) return 'QUOTE';
    if (/shipment-preparations/.test(path)) return 'PREPARATION';
    if (/\/shipments(?:\/|$)/.test(path)) return 'BOOKING';
    if (/\/facilities(?:\/|$)/.test(path)) return 'FACILITY';
    return 'OTHER_API';
  } catch { return; }
}

/** Diagnostic codes/numbers only; never accepts error objects, bodies or step titles. */
export class FacilityTiming {
  private readonly started: number;
  private sequence = 0;
  private previous = 0;
  private stageStarted = 0;
  private stage = 'START';
  private ended = false;
  private sinkUnavailable = false;
  constructor(private readonly options: { enabled: boolean; sink: (line: string) => void; clock?: () => number; maxRecords?: number }) {
    this.started = this.clock();
  }
  private clock() { return (this.options.clock ?? (() => performance.now()))(); }
  private elapsed() {
    const value = this.clock() - this.started;
    this.previous = Number.isFinite(value) ? Math.max(this.previous, Math.round(value * 1000) / 1000) : this.previous;
    return this.previous;
  }
  private emit(code: string, data: Record<string, number | string> = {}) {
    if (!this.options.enabled || this.ended) return;
    const limit = Math.max(1, Math.min(1024, this.options.maxRecords ?? 1024));
    if (this.sequence >= limit) return;
    const line = JSON.stringify({ sequence: ++this.sequence, code, stage: this.stage, elapsedMs: this.elapsed(), ...data }) + '\n';
    try { this.options.sink(line); } catch { this.sinkUnavailable = true; }
  }
  mark(value: string) {
    const now = this.elapsed();
    this.emit('STAGE_END', { durationMs: Math.max(0, now - this.stageStarted) });
    this.stage = stages.has(value) ? value : 'UNKNOWN'; this.stageStarted = now;
    this.emit('STAGE_START');
  }
  async action<T>(line: number, column: number, run: () => T | Promise<T>): Promise<T> {
    const at = this.elapsed();
    const source = { line: Number.isSafeInteger(line) && line > 0 ? line : 0, column: Number.isSafeInteger(column) && column > 0 ? column : 0 };
    this.emit('ACTION_START', source);
    let result = 'ERROR';
    try { const value = await run(); result = 'OK'; return value; }
    finally { this.emit('ACTION_END', { ...source, result, durationMs: Math.max(0, this.elapsed() - at) }); }
  }
  http(kind: string, method: string, status: number, durationMs: number, ttfbMs = -1, downloadMs = -1, failed = false) {
    const duration = (v: number) => Number.isFinite(v) && v >= 0 ? Math.round(v * 1000) / 1000 : -1;
    this.emit(failed ? 'HTTP_FAILED' : 'HTTP_END', { kind: kinds.has(kind) ? kind : 'OTHER_API', method: methods.has(method) ? method : 'OTHER', status: Number.isInteger(status) && status >= 100 && status <= 599 ? status : 0, durationMs: duration(durationMs), ttfbMs: duration(ttfbMs), downloadMs: duration(downloadMs) });
  }
  httpPending(kind: string, method: string, durationMs: number, status = 0) {
    this.emit('HTTP_PENDING', { status: Number.isInteger(status) && status >= 100 && status <= 599 ? status : 0, kind: kinds.has(kind) ? kind : 'OTHER_API', method: methods.has(method) ? method : 'OTHER', durationMs: Number.isFinite(durationMs) && durationMs >= 0 ? Math.round(durationMs * 1000) / 1000 : -1 });
  }
  ready(code: string) { if (['DOM_READY', 'LOAD', 'CLOSE', 'CRASH', 'DOWNLOAD'].includes(code)) this.emit(code); }
  finish(status: string) {
    if (this.ended) return;
    this.emit('RESULT', { result: results.has(status) ? status : 'UNKNOWN', diagnosticSink: this.sinkUnavailable ? 'UNAVAILABLE' : 'AVAILABLE' });
    this.ended = true;
  }
}

type TimingIo = { open: (path: string) => number; write: (file: number, line: string) => void; close: (file: number) => void };
const defaultIo: TimingIo = { open: path => openSync(path, 'wx', 0o600), write: (file, line) => { writeSync(file, line); }, close: closeSync };

export function observeFacilityTiming(page: Page, origin: string, directory: string, io: TimingIo = defaultIo) {
  return observeTiming(page, origin, directory, io, 'facility');
}

// Only these four same-origin GETs matter before the load is selected. Never retain a site ID or query.
function assignmentRead(path: string) {
  if (path === '/api/v1/ops/sites') return 'SITES';
  switch (/^\/api\/v1\/ops\/sites\/[a-f0-9-]{36}\/([^/]+)$/.exec(path)?.[1]) {
    case 'delivery-assignments': return 'ASSIGNMENTS';
    case 'delivery-eligibility': return 'ELIGIBILITY';
    case 'delivery-assignment-candidates': return 'CANDIDATES';
  }
}

function intakeRead(path: string) {
  if (/^\/api\/v1\/ops\/sites\/[a-f0-9-]{36}\/receipts\/[a-f0-9-]{36}$/.test(path)) return 'INTAKE_RECEIPT';
  if (/^\/api\/v1\/ops\/sites\/[a-f0-9-]{36}\/shipments\/[a-f0-9-]{36}\/intake-receipt$/.test(path)) return 'INTAKE_HISTORY';
}

type Phase = 'assignment' | 'release-write' | 'intake';
export function observeAssignmentTiming(page: Page, phase: Phase) {
  return observeTiming(page, process.env.S003_BROWSER_ORIGIN!, process.env.S003_BROWSER_PRIVATE_DIRECTORY!, defaultIo, phase);
}

function observeTiming(page: Page, origin: string, directory: string, io: TimingIo, mode: 'facility' | Phase) {
  const enabled = mode === 'facility' ? process.env.FACILITY_BOUNDED_DIAGNOSTICS === '1' : process.env.S003_TEST_ASSIGNMENT_TIMING === '1';
  let file: number | undefined, available = enabled;
  if (enabled) { try { file = io.open(resolve(directory, mode + '-timing.jsonl')); } catch { available = false; } }
  const timing = new FacilityTiming({ enabled, sink: line => {
    if (file === undefined) throw new Error('DIAGNOSTIC_OUTPUT_UNAVAILABLE');
    try { io.write(file, line); } catch { available = false; throw new Error('DIAGNOSTIC_OUTPUT_UNAVAILABLE'); }
  } });
  const pending = new Map<Request, { kind: string; at: number; status: number }>();
  const begin = (request: Request) => {
    if (pending.size >= 128) return;
    let url: URL;
    try { url = new URL(request.url()); } catch { return; }
    if (url.origin !== origin) return;
    // Distinguish a rejected login from a missing /me. Never read credentials, cookies or response bodies.
    const method = request.method();
    let kind: string | undefined;
    if (mode === 'facility') kind = facilityRequestKind(request.url());
    else if (mode === 'intake') kind = method === 'GET' ? intakeRead(url.pathname) : undefined;
    else if (method === 'POST' && url.pathname === '/api/v1/ops-auth/login') kind = 'OPS_LOGIN';
    else if (method === 'GET' && url.pathname === '/api/v1/ops-auth/csrf') kind = 'OPS_CHALLENGE';
    else if (method === 'GET' && url.pathname === '/api/v1/ops-auth/me') kind = 'OPS_SUBJECT';
    else if (method === 'GET') kind = assignmentRead(url.pathname);
    if (kind) pending.set(request, { kind, at: performance.now(), status: 0 });
  };
  // Capture status on receipt of headers. The body may still be pending when an assertion fails.
  const headers = (response: Response) => {
    const record = pending.get(response.request());
    if (record) record.status = response.status();
  };
  const end = (request: Request, failed = false) => {
    const record = pending.get(request); if (!record) return;
    pending.delete(request);
    const wire = request.timing();
    timing.http(record.kind, request.method(), record.status, performance.now() - record.at,
      wire.responseStart >= 0 && wire.requestStart >= 0 ? wire.responseStart - wire.requestStart : -1,
      wire.responseEnd >= 0 && wire.responseStart >= 0 ? wire.responseEnd - wire.responseStart : -1, failed);
  };
  const failed = (request: Request) => end(request, true);
  const dom = () => timing.ready('DOM_READY'), load = () => timing.ready('LOAD'), close = () => timing.ready('CLOSE'), crash = () => timing.ready('CRASH'), download = () => timing.ready('DOWNLOAD');
  if (enabled) {
    page.on('request', begin); page.on('response', headers); page.on('requestfinished', end); page.on('requestfailed', failed);
    page.on('domcontentloaded', dom); page.on('load', load); page.on('close', close); page.on('crash', crash); page.on('download', download);
  }
  let closed = false;
  return { timing, outputAvailable: () => available, finish(status: string) {
    if (closed) return; closed = true;
    for (const [request, record] of pending) timing.httpPending(record.kind, request.method(), performance.now() - record.at, record.status);
    timing.finish(status);
    if (!enabled) return;
    const remove = [() => page.off('request', begin), () => page.off('response', headers), () => page.off('requestfinished', end), () => page.off('requestfailed', failed),
      () => page.off('domcontentloaded', dom), () => page.off('load', load), () => page.off('close', close), () => page.off('crash', crash), () => page.off('download', download)];
    for (const dispose of remove) { try { dispose(); } catch { available = false; } }
    pending.clear();
    if (file !== undefined) { try { io.close(file); } catch { available = false; } }
  } };
}
