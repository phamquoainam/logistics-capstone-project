import { expect, test } from '@playwright/test';
import { decodeCandidateNetworkPage } from '../src/customer/network-event-contract.proposed';
import type { CandidateNetworkBinding } from '../src/customer/network-event-contract.proposed';

// Explicit synthetic contract fixtures; never source/runtime or E2E evidence.
const ids = Array.from({ length: 12 }, (_, i) => `10000000-0000-4000-8000-${String(i + 1).padStart(12, '0')}`);
const [shipment, p1, p2, foreign, site, s1, sort, seal, outbound, received] = ids;
const binding: CandidateNetworkBinding = { shipmentId: shipment, parcelIds: [p1, p2], size: 20,
  anchors: [{ parcelId: p1, sourceEventId: s1 }, { parcelId: p2, sourceEventId: s1 }] };
function event(id = sort, type = 'SORT_DECISION_RECORDED', kind = 'SORT_DECISION', previous = s1, parcels = [p1]) {
  return { sourceEventId: id, shipmentId: shipment, parcelIds: parcels, sourceKind: kind, type,
    occurredAt: '2026-12-03T10:05:00Z', siteId: site,
    previousMovementRefs: parcels.map(parcelId => ({ parcelId, sourceEventId: previous })) };
}
function page(items: unknown[] = [event()]) {
  return { contractVersion: 'NER-V1', shipmentId: shipment, items, nextCursor: null as string | null,
    hasNext: false, observedAt: '2026-12-03T12:00:00Z' };
}
const invalid = (value: unknown, b = binding) => expect(() => decodeCandidateNetworkPage(value, b)).toThrow('CANDIDATE_NETWORK_RESPONSE_INVALID');

test('same-Station anchor binds only the actual Shipment Parcel subset; no source state is invented', () => {
  const result = decodeCandidateNetworkPage(page(), binding);
  expect(result.items[0].parcelIds).toEqual([p1]);
  expect(result.items[0]).not.toHaveProperty('state');
  expect(result).not.toHaveProperty('paymentState');
  expect(result).not.toHaveProperty('shipmentStatus');
});

test('server causal order crosses pages despite handover clock skew', () => {
  const one = decodeCandidateNetworkPage({ ...page([event()]), hasNext: true, nextCursor: 'opaque-snapshot-page-2' }, { ...binding, size: 1 });
  const two = decodeCandidateNetworkPage(page([event(seal, 'MANIFEST_SEALED', 'MANIFEST', sort)]), binding, one.items);
  const handover = { ...event(outbound, 'TRANSFER_HANDED_OVER', 'TRANSFER', seal), occurredAt: '2026-12-03T09:59:00Z' };
  const three = decodeCandidateNetworkPage(page([handover, event(received, 'HUB_PARCELS_RECEIVED', 'TRANSFER', outbound)]), binding, [...one.items, ...two.items]);
  expect([...one.items, ...two.items, ...three.items].map(e => e.sourceEventId)).toEqual([sort, seal, outbound, received]);
  expect(three.items[0].occurredAt).toBe('2026-12-03T09:59:00Z');
});

test('a successor cannot arrive before its real predecessor, including in the same page', () => {
  invalid(page([event(outbound, 'TRANSFER_HANDED_OVER', 'TRANSFER', seal), event(seal, 'MANIFEST_SEALED', 'MANIFEST', sort)]));
  invalid(page([event(outbound, 'TRANSFER_HANDED_OVER', 'TRANSFER', foreign)]));
});

test('partial receipt does not imply receiving the other Parcel, whole Shipment delivery or custody', () => {
  const first = decodeCandidateNetworkPage(page([event(outbound, 'TRANSFER_HANDED_OVER', 'TRANSFER', s1, [p1, p2])]), binding);
  const result = decodeCandidateNetworkPage(page([event(received, 'HUB_PARCELS_RECEIVED', 'TRANSFER', outbound, [p2])]), binding, first.items);
  expect(result.items[0].parcelIds).toEqual([p2]);
  expect(Object.keys(result.items[0]).sort()).toEqual(['sourceEventId', 'shipmentId', 'parcelIds', 'sourceKind', 'type', 'occurredAt', 'siteId', 'previousMovementRefs'].sort());
});

test('foreign Shipment, Parcel and predecessor Parcel never enter a page', () => {
  invalid({ ...page(), shipmentId: foreign });
  invalid(page([{ ...event(), shipmentId: foreign }]));
  invalid(page([{ ...event(), parcelIds: [foreign] }]));
  invalid(page([{ ...event(), previousMovementRefs: [{ parcelId: p2, sourceEventId: s1 }] }]));
  invalid(page(), { ...binding, anchors: [{ parcelId: foreign, sourceEventId: s1 }] });
});

test('private fields are rejected at every envelope level without echoing sensitive content', () => {
  for (const privateField of ['actorId', 'sourceVersion', 'sourceSequence', 'proofUrl', 'address', 'totalVnd', 'fullManifestParcels']) {
    for (const value of [{ ...page(), [privateField]: 'synthetic-private-value' }, page([{ ...event(), [privateField]: 'synthetic-private-value' }])]) {
      try { decodeCandidateNetworkPage(value, binding); throw new Error('SHOULD_REJECT'); }
      catch (e) { expect((e as Error).message).toBe('CANDIDATE_NETWORK_RESPONSE_INVALID'); }
    }
  }
  invalid(page([{ ...event(), previousMovementRefs: [{ ...binding.anchors[0], receiptKey: 'synthetic-private-value' }] }]));
});

test('unsupported source/type and uncontracted delivery milestones fail closed', () => {
  for (const [type, kind] of [['MANIFEST_SEALED', 'TRANSFER'], ['DELIVERED', 'TRANSFER'], ['DRIVER_ARRIVED', 'TRANSFER'], ['toString', 'TRANSFER']]) {
    invalid(page([event(sort, type, kind)]));
  }
  invalid({ ...page(), contractVersion: 'NER-V2' });
});

test('duplicate event, Parcel, predecessor and self-reference are rejected', () => {
  invalid(page([event(), event()]));
  invalid(page([{ ...event(), parcelIds: [p1, p1] }]));
  invalid(page([{ ...event(), previousMovementRefs: [binding.anchors[0], binding.anchors[0]] }]));
  invalid(page([event(sort, 'SORT_DECISION_RECORDED', 'SORT_DECISION', sort)]));
  const first = decodeCandidateNetworkPage(page(), binding);
  expect(() => decodeCandidateNetworkPage(page(), binding, first.items)).toThrow();
});

test('malformed UUID, timestamp, shapes, source absence and paging are not an empty success', () => {
  for (const value of [null, {}, [], { ...page(), items: null }, { ...page(), observedAt: 'yesterday' },
    page([{ ...event(), occurredAt: '2026-12-03' }]), page([{ ...event(), siteId: '00000000-0000-0000-0000-000000000000' }]),
    page([{ ...event(), parcelIds: [] }]), { ...page(), hasNext: true }, { ...page(), nextCursor: 'unexpected' },
    { ...page([]), hasNext: true, nextCursor: 'cursor' }, { ...page(), hasNext: true, nextCursor: '' }]) invalid(value);
  invalid(page([event(), event(seal, 'MANIFEST_SEALED', 'MANIFEST', sort)]), { ...binding, size: 1 });
  invalid(page(), { ...binding, parcelIds: [p1, p1] });
  invalid(page(), { ...binding, size: 51 });
});

test('a legitimate empty terminal page is distinct from missing or corrupt source', () => {
  expect(decodeCandidateNetworkPage(page([]), binding).items).toEqual([]);
  invalid(undefined);
});

test('calendar normalization and reuse of an S1 anchor identity cannot fabricate a new event', () => {
  invalid(page([{ ...event(), occurredAt: '2026-02-30T10:05:00Z' }]));
  invalid(page([{ ...event(), sourceEventId: s1, previousMovementRefs: [] }]));
});

test('decoded fixtures are immutable copies; source mutation cannot rewrite prior events', () => {
  const input = page(), decoded = decodeCandidateNetworkPage(input, binding);
  input.items[0].parcelIds.push(p2);
  input.items[0].previousMovementRefs[0].sourceEventId = foreign;
  expect(decoded.items[0].parcelIds).toEqual([p1]);
  expect(decoded.items[0].previousMovementRefs[0].sourceEventId).toBe(s1);
  expect(Object.isFrozen(decoded.items[0].previousMovementRefs[0])).toBe(true);
});
