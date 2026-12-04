import { act, fireEvent, render } from '@testing-library/react-native';
import React from 'react';

import { CourierLinehaulService } from '../src/features/linehaul/courierLinehaulService';
import { LinehaulTripScreen } from '../src/features/linehaul/LinehaulTripScreen';
import { createScopedFixtureLinehaulTransport } from './support/linehaulTransportFixture';

const DRIVER_ID = '11111111-1111-4111-8111-111111111111';
const OTHER_DRIVER_ID = '22222222-2222-4222-8222-222222222222';

describe('CUR-06 Line-haul consumer foundation (fixture scoped)', () => {
  test('lists only trips returned for the authenticated fixture context', async () => {
    const transport = createScopedFixtureLinehaulTransport(DRIVER_ID);
    const service = new CourierLinehaulService(transport);

    expect(await service.listTrips()).toEqual({
      items: [expect.objectContaining({ id: 'trip-test-001', status: 'ASSIGNED' })],
      total: 1,
      nextAfter: null,
    });

    const otherDriverService = new CourierLinehaulService(
      createScopedFixtureLinehaulTransport(OTHER_DRIVER_ID),
    );
    expect(await otherDriverService.listTrips()).toEqual({
      items: [],
      total: 0,
      nextAfter: null,
    });
  });

  test('mobile screen displays assigned trip read-only without physical actions', async () => {
    const transport = createScopedFixtureLinehaulTransport(DRIVER_ID);
    const service = new CourierLinehaulService(transport);
    const screen = await render(<LinehaulTripScreen service={service} />);

    expect(await screen.findByTestId('linehaul-trip-trip-test-001')).toBeOnTheScreen();
    expect(await screen.findByText('AP-P-00000000000000000000000000000001')).toBeOnTheScreen();
    expect(screen.queryByTestId('linehaul-handover-button')).toBeNull();
    expect(screen.queryByTestId('linehaul-depart-button')).toBeNull();
    expect(screen.queryByTestId('linehaul-arrive-button')).toBeNull();
  });

  test('mobile screen does not display fixture trips or mutation actions without a producer', async () => {
    const screen = await render(<LinehaulTripScreen />);

    expect(screen.getByText(/Chưa có kết nối tới producer Dispatch thật/i)).toBeOnTheScreen();
    expect(screen.queryByTestId('linehaul-trip-trip-test-001')).toBeNull();
    expect(screen.queryByTestId('linehaul-handover-button')).toBeNull();
  });

  test('surfaces read failures instead of leaving an unhandled request', async () => {
    const service = new CourierLinehaulService({
      listAssignedTrips: async () => {
        throw new Error('test failure');
      },
      getAssignedTrip: async () => {
        throw new Error('not called');
      },
    });
    const screen = await render(<LinehaulTripScreen service={service} />);

    expect(await screen.findByTestId('linehaul-load-error')).toBeOnTheScreen();
    expect(screen.getByText(/test failure/i)).toBeOnTheScreen();
  });

  test('loads additional assigned trips using the returned page cursor', async () => {
    const first = {
      id: 'trip-page-1',
      code: 'AP-T-00000000000000000000000000000001',
      status: 'ASSIGNED' as const,
      manifestId: 'manifest-1',
      manifestVersion: 1,
      sealId: 'seal-1',
      itemCount: 1,
      originSiteId: 'site-origin-001',
      destinationCode: 'HUB-HCM-01',
    };
    const second = { ...first, id: 'trip-page-2', manifestId: 'manifest-2' };
    const listAssignedTrips = jest.fn()
      .mockResolvedValueOnce({ items: [first], total: 2, nextAfter: 'cursor-1' })
      .mockResolvedValueOnce({ items: [second], total: 2, nextAfter: null });
    const service = new CourierLinehaulService({
      listAssignedTrips,
      getAssignedTrip: async (tripId) => ({
        ...((tripId === first.id) ? first : second),
        items: [],
      }),
    });
    const screen = await render(<LinehaulTripScreen service={service} />);

    await screen.findByTestId('linehaul-trip-trip-page-1');
    await act(async () => {
      fireEvent.press(screen.getByTestId('linehaul-load-more'));
    });

    expect(await screen.findByTestId('linehaul-trip-trip-page-2')).toBeOnTheScreen();
    expect(listAssignedTrips).toHaveBeenNthCalledWith(2, 'cursor-1');
  });
});
