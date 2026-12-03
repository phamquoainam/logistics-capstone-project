import { fireEvent, render } from '@testing-library/react-native';
import React from 'react';

import { CourierLinehaulService } from '../src/features/linehaul/courierLinehaulService';
import { LinehaulTripScreen } from '../src/features/linehaul/LinehaulTripScreen';
import { createScopedFixtureLinehaulTransport } from '../src/features/linehaul/linehaulTransport';

const DRIVER_ID = '11111111-1111-4111-8111-111111111111';
const OTHER_DRIVER_ID = '22222222-2222-4222-8222-222222222222';

describe('CUR-06 Line-haul consumer foundation (fixture scoped)', () => {
  test('blocks depart before handover and keeps custody unchanged', async () => {
    const transport = createScopedFixtureLinehaulTransport();
    const service = new CourierLinehaulService(transport);

    const beforeDepart = await service.depart({
      tripId: 'trip-m0-001',
      driverId: DRIVER_ID,
    });
    expect(beforeDepart.accepted).toBe(false);
    expect(beforeDepart.reason).toBe('NOT_HANDOVER_CONFIRMED');
    expect(beforeDepart.custodyChanged).toBe(false);

    const wrongSeal = await transport.acknowledgeHandover({
      tripId: 'trip-m0-001',
      driverId: DRIVER_ID,
      sealId: 'seal-wrong',
      operationId: 'wrong-seal',
    });
    expect(wrongSeal.accepted).toBe(false);
    expect(wrongSeal.reason).toBe('INVALID_SEAL');
  });

  test('wrong driver is denied and arrival never changes holder to Hub', async () => {
    const transport = createScopedFixtureLinehaulTransport();
    const service = new CourierLinehaulService(transport);

    const wrongDriver = await service.acknowledgeHandover({
      tripId: 'trip-m0-001',
      driverId: OTHER_DRIVER_ID,
      sealId: 'seal-m0-001',
    });
    expect(wrongDriver.accepted).toBe(false);
    expect(wrongDriver.reason).toBe('WRONG_DRIVER');
    expect(wrongDriver.custodyChanged).toBe(false);

    await service.acknowledgeHandover({
      tripId: 'trip-m0-001',
      driverId: DRIVER_ID,
      sealId: 'seal-m0-001',
    });
    await service.depart({ tripId: 'trip-m0-001', driverId: DRIVER_ID });
    const arrived = await service.arrive({
      tripId: 'trip-m0-001',
      driverId: DRIVER_ID,
    });

    expect(arrived.accepted).toBe(true);
    expect(arrived.status).toBe('ARRIVED');
    expect(arrived.custodyChanged).toBe(false);
  });

  test('retry of depart and arrival keeps one idempotent operation result', async () => {
    const transport = createScopedFixtureLinehaulTransport();
    const service = new CourierLinehaulService(transport);

    await service.acknowledgeHandover({
      tripId: 'trip-m0-001',
      driverId: DRIVER_ID,
      sealId: 'seal-m0-001',
    });
    const firstDepart = await service.depart({
      tripId: 'trip-m0-001',
      driverId: DRIVER_ID,
    });
    const repeatedDepart = await service.depart({
      tripId: 'trip-m0-001',
      driverId: DRIVER_ID,
    });

    expect(repeatedDepart).toEqual(firstDepart);
  });

  test('mobile trip screen preserves handover-before-depart behavior', async () => {
    const transport = createScopedFixtureLinehaulTransport();
    const service = new CourierLinehaulService(transport);
    const screen = await render(
      <LinehaulTripScreen actorId={DRIVER_ID} service={service} />,
    );

    await fireEvent.press(screen.getByTestId('linehaul-depart-button'));
    expect(await screen.findByText(/chưa xác nhận bàn giao/i)).toBeOnTheScreen();

    await fireEvent.press(screen.getByTestId('linehaul-handover-button'));
    expect(await screen.findByText(/Chỉ có thể khởi hành sau bước này/i)).toBeOnTheScreen();

    await fireEvent.press(screen.getByTestId('linehaul-depart-button'));
    expect(await screen.findByText(/Đã ghi khởi hành/i)).toBeOnTheScreen();

    await fireEvent.press(screen.getByTestId('linehaul-arrive-button'));
    expect(await screen.findByText(/Holder Hub vẫn chưa được chuyển/i)).toBeOnTheScreen();
  });
});
