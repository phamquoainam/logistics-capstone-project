import { closeSync, openSync, writeSync } from 'node:fs';
import { resolve } from 'node:path';
import type { Page, Request } from '@playwright/test';

const stages = new Set(['START', 'SITE_CREATE', 'SITE_FORM', 'SITE_CONTACT', 'SITE_METADATA', 'SITE_SAVE', 'SITE_TEAM', 'SITE_BOOKING', 'SITE_QUOTE', 'SITE_PARCELS', 'SITE_MANAGEMENT', 'SITE_FINANCE', 'PREPARATION', 'HANDOVER', 'DONE', 'CLEANUP']);
const results = new Set(['passed', 'failed', 'timedOut', 'skipped', 'interrupted']);
const methods = new Set(['GET', 'POST', 'PATCH', 'PUT', 'DELETE']);
const kinds = new Set(['QUOTE', 'BOOKING', 'HANDOVER', 'FACILITY', 'PREPARATION', 'PDF', 'OTHER_API']);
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
    const limit = Math.max(1, Math.min(384, this.options.maxRecords ?? 384));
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
  http(kind: string, method: string, status: number, durationMs: number, ttfbMs = -1, downloadMs = -1) {
    const duration = (v: number) => Number.isFinite(v) && v >= 0 ? Math.round(v * 1000) / 1000 : -1;
    this.emit('HTTP_END', { kind: kinds.has(kind) ? kind : 'OTHER_API', method: methods.has(method) ? method : 'OTHER', status: Number.isInteger(status) && status >= 100 && status <= 599 ? status : 0, durationMs: duration(durationMs), ttfbMs: duration(ttfbMs), downloadMs: duration(downloadMs) });
  }
  ready(code: string) { if (['DOM_READY', 'LOAD', 'CLOSE', 'CRASH', 'DOWNLOAD'].includes(code)) this.emit(code); }
  finish(status: string) {
    if (this.ended) return;
    this.emit('RESULT', { result: results.has(status) ? status : 'UNKNOWN', diagnosticSink: this.sinkUnavailable ? 'UNAVAILABLE' : 'AVAILABLE' });
    this.ended = true;
  }
}

export function observeFacilityTiming(page: Page, origin: string, directory: string) {
  const enabled = process.env.FACILITY_BOUNDED_DIAGNOSTICS === '1';
  const file = enabled ? openSync(resolve(directory, 'facility-timing.jsonl'), 'wx', 0o600) : undefined;
  const timing = new FacilityTiming({ enabled, sink: line => { if (file !== undefined) writeSync(file, line); } });
  const pending = new Map<Request, { kind: string; at: number }>();
  const begin = (request: Request) => {
    if (!enabled || new URL(request.url()).origin !== origin) return;
    const kind = facilityRequestKind(request.url());
    if (kind && pending.size < 128) pending.set(request, { kind, at: performance.now() });
  };
  const end = (request: Request) => {
    const record = pending.get(request); if (!record) return;
    pending.delete(request);
    const wire = request.timing();
    void request.response().then(response => timing.http(record.kind, request.method(), response?.status() ?? 0, performance.now() - record.at,
      wire.responseStart >= 0 && wire.requestStart >= 0 ? wire.responseStart - wire.requestStart : -1,
      wire.responseEnd >= 0 && wire.responseStart >= 0 ? wire.responseEnd - wire.responseStart : -1),
    () => timing.http(record.kind, request.method(), 0, performance.now() - record.at));
  };
  const dom = () => timing.ready('DOM_READY'), load = () => timing.ready('LOAD'), close = () => timing.ready('CLOSE'), crash = () => timing.ready('CRASH'), download = () => timing.ready('DOWNLOAD');
  if (enabled) {
    page.on('request', begin); page.on('requestfinished', end); page.on('requestfailed', end);
    page.on('domcontentloaded', dom); page.on('load', load); page.on('close', close); page.on('crash', crash); page.on('download', download);
  }
  let closed = false;
  return { timing, finish(status: string) {
    if (closed) return; closed = true;
    timing.finish(status);
    if (!enabled) return;
    page.off('request', begin); page.off('requestfinished', end); page.off('requestfailed', end);
    page.off('domcontentloaded', dom); page.off('load', load); page.off('close', close); page.off('crash', crash); page.off('download', download);
    pending.clear(); if (file !== undefined) closeSync(file);
  } };
}
