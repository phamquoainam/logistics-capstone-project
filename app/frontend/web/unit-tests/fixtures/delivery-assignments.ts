export const assignmentSite = '22222222-2222-4222-8222-222222222222';
export const assignmentCourier = '11111111-1111-4111-8111-111111111111';
export const assignmentId = '33333333-3333-4333-8333-333333333333';
export const assignmentShipment = '44444444-4444-4444-8444-444444444444';
export const assignmentTime = '2026-12-06T08:00:00Z';
export function assignmentFixture(count = 2) {
  const items = Array.from({ length: count }, (_, index) => ({ binding: { parcelId: `00000000-0000-4000-8000-${(index + 1).toString(16).padStart(12, '0')}`, shipmentId: assignmentShipment }, custodyVersion: 5 }));
  return { assignment: { id: assignmentId, siteId: assignmentSite, courierId: assignmentCourier, version: 1, state: 'ASSIGNED' as const, items, createdAt: assignmentTime, updatedAt: assignmentTime },
    labels: items.map(item => ({ ...item.binding, barcode: 'AP-P-' + item.binding.parcelId.replaceAll('-', '') })) };
}
