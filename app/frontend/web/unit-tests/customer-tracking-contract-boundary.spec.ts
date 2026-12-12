import { expect, test } from '@playwright/test';
import { createCustomerClient } from '../src/customer/client';
import type { PilotHandling } from '../src/customer/client';
import { managementFixture } from '../ui-unit-tests/support/management-fixture';
import { businessContextsFixture } from '../ui-unit-tests/support/business-fixture';

// Contract preparation against the CURRENT public Customer client, with explicit
// transport fixtures. No proposed Network event model/endpoint is activated.
const account = '10000000-0000-4000-8000-000000000001';
const shipment = '10000000-0000-4000-8000-000000000002';
const parcelIds = ['10000000-0000-4000-8000-000000000003', '10000000-0000-4000-8000-000000000004'];
const context = { ...businessContextsFixture[0], permissions: [...businessContextsFixture[0].permissions, 'shipment.draft.read'] as typeof businessContextsFixture[0]['permissions'] };
function accepted(): PilotHandling {
  return { shipmentId: shipment, state: 'AT_STATION', version: 1, parcels: parcelIds.map((parcelId, i) => ({ parcelId, parcelNumber: i + 1, barcode: 'AP-P-' + parcelId.replaceAll('-', ''), state: 'AT_STATION' })), events: [{ id: account, type: 'CARRIER_ACCEPTED_AT_STATION', stationCode: 'SIM-DROP-A1', occurredAt: '2026-11-30T00:00:00Z', provenance: 'SIMULATION' }], labelAvailable: true, simulation: true };
}

for (const audience of ['PERSONAL', 'BUSINESS'] as const) {
  function fixture(response: () => Response) {
    const calls: { path: string; method: string }[] = [], now = Date.now();
    const client = createCustomerClient({ lock: work => work(), now: () => now, fetch: async (input, init = {}) => {
      const path = String(input);
      if (path.endsWith('/csrf')) return Response.json({ challenge: 'synthetic-csrf' });
      if (path.endsWith('/refresh')) return Response.json({ accountId: account, accessToken: 'synthetic-access', expiresAt: new Date(now + 900000).toISOString() });
      if (path.endsWith('/me')) return Response.json({ accountId: account, displayName: 'Synthetic', verifiedEmail: 'synthetic@example.invalid', securityVersion: 1 });
      calls.push({ path, method: init.method ?? 'GET' }); return response();
    } });
    const read = () => audience === 'PERSONAL' ? client.readPilotHandling(shipment) : client.readBusinessHandling(context, shipment);
    return { client, calls, read };
  }

  test(audience + ' reader retains the exact two-Parcel Station event and uses only its approved GET', async () => {
    const value = accepted(), f = fixture(() => Response.json(value, { headers: { 'Cache-Control': 'no-store' } }));
    try {
      await f.client.initialize(); expect(await f.read()).toEqual(value);
      expect(f.calls).toEqual([{ path: audience === 'PERSONAL' ? '/api/v1/customer/shipments/' + shipment + '/handling' : '/api/v1/merchant-organizations/' + context.organizationId + '/shipments/' + shipment + '/handling', method: 'GET' }]);
    } finally { f.client.dispose(); }
  });

  test(audience + ' handling requires a scalar state consistent with the receipt version', async () => {
    const pending = {
      ...accepted(), state: 'WAITING_FOR_HANDOVER', version: 0, events: [],
      parcels: accepted().parcels.map(p => ({ ...p, state: 'NOT_ACCEPTED' })),
    };
    let payload: unknown = pending;
    const f = fixture(() => Response.json(payload, { headers: { 'Cache-Control': 'no-store' } }));
    try {
      await f.client.initialize();
      expect(await f.read()).toEqual(pending);
      for (const state of [['AT_STATION'], ['WAITING_FOR_HANDOVER'], 'AT_STATION', null]) {
        payload = { ...pending, state };
        await expect(f.read()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
      }
      expect(f.calls).toHaveLength(5);
    } finally { f.client.dispose(); }
  });

  if (audience === 'PERSONAL') {
    test('Personal list rejects a malformed status even without a status filter', async () => {
      const query = new URLSearchParams();
      const page = managementFixture(query, 2);
      let payload: unknown = page;
      const f = fixture(() => Response.json(payload, { headers: { 'Cache-Control': 'no-store' } }));
      try {
        await f.client.initialize();
        expect(await f.client.listPersonalManagement(query)).toEqual(page);
        for (const item of page.items) {
          payload = { ...page, items: page.items.map(row => row === item ? { ...row, status: [row.status] } : row) };
          await expect(f.client.listPersonalManagement(query)).rejects.toMatchObject({ code: 'RESPONSE_INVALID' });
        }
        expect(f.calls).toHaveLength(3);
      } finally { f.client.dispose(); }
    });
  }

  test(audience + ' reader cannot derive Hub arrival from an unapproved state or event type', async () => {
    for (const value of [{ ...accepted(), state: 'AT_HUB' }, ...['SORT_DECISION_RECORDED', 'MANIFEST_SEALED', 'TRANSFER_HANDED_OVER', 'HUB_PARCELS_RECEIVED', 'TRANSFER_RECONCILED', 'DELIVERED'].map(type => ({ ...accepted(), events: [{ ...accepted().events[0], type }] }))]) {
      const f = fixture(() => Response.json(value, { headers: { 'Cache-Control': 'no-store' } }));
      try { await f.client.initialize(); await expect(f.read()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' }); expect(f.calls).toHaveLength(1); }
      finally { f.client.dispose(); }
    }
  });

  test(audience + ' reader cannot reuse a foreign Shipment or silently consume proposed paging metadata', async () => {
    for (const value of [{ ...accepted(), shipmentId: account }, { ...accepted(), nextCursor: 'synthetic-unapproved-cursor' }]) {
      const f = fixture(() => Response.json(value, { headers: { 'Cache-Control': 'no-store' } }));
      try { await f.client.initialize(); await expect(f.read()).rejects.toMatchObject({ code: 'RESPONSE_INVALID' }); expect(f.calls).toHaveLength(1); }
      finally { f.client.dispose(); }
    }
  });

  test(audience + ' denied and unavailable reads remain errors instead of empty tracking or a blind retry', async () => {
    for (const [status, code] of [[403, 'AUTHORITY_REQUIRED'], [404, 'RESOURCE_NOT_FOUND'], [503, 'SOURCE_UNAVAILABLE']] as const) {
      const f = fixture(() => Response.json({ code }, { status }));
      try { await f.client.initialize(); await expect(f.read()).rejects.toMatchObject({ status }); expect(f.calls).toHaveLength(1); }
      finally { f.client.dispose(); }
    }
  });
}
