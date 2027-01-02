import React from 'react';
import { AppState } from 'react-native';
import { act, fireEvent, render } from '@testing-library/react-native';
import { CourierDeliveryCompletionPanel, CourierDeliveryCompletionRecovery } from '../src/features/delivery/CourierDeliveryCompletionPanel';
import { CourierDeliveryAssignmentsPanel } from '../src/features/delivery/CourierDeliveryAssignmentsPanel';
import type { CourierDeliveryAssignmentService } from '../src/features/delivery/courierDeliveryAssignmentService';
import type { CourierDeliveryCompletionService } from '../src/features/delivery/courierDeliveryCompletionService';
import type { CourierDeliveryLoad } from '../src/features/delivery/courierDeliveryAssignments';
import { CapturedPodPhoto, CourierPodPhotoCapture } from '../src/features/delivery/courierPodPhoto';
import { CourierApiError } from '../src/platform/api/courierNativeApi';

const mockPermission = jest.fn(async () => ({ granted: true }));
let mockGranted = true;
const initialState = AppState.currentState;
beforeEach(() => { AppState.currentState = 'active'; });
afterEach(() => { AppState.currentState = initialState; });
jest.mock('expo-camera',()=>{const native=jest.requireActual('react-native') as typeof import('react-native');return{CameraView:native.View,useCameraPermissions:()=>[{granted:mockGranted},mockPermission]};});
const ACCOUNT='11111111-1111-4111-8111-111111111111',SITE='22222222-2222-4222-8222-222222222222',ASSIGNMENT='33333333-3333-4333-8333-333333333333',SHIPMENT='55555555-5555-4555-8555-555555555555',POD='66666666-6666-4666-8666-666666666666';
function fixture(count=1){
 const items=Array.from({length:count},(_,n)=>({binding:{parcelId:`00000000-0000-4000-8000-${String(n+1).padStart(12,'0')}`,shipmentId:SHIPMENT},custodyVersion:5}));
 const load:CourierDeliveryLoad={assignment:{id:ASSIGNMENT,version:3,siteId:SITE,courierId:ACCOUNT,state:'ASSIGNED',items,createdAt:'2026-12-06T00:00:00Z',updatedAt:'2026-12-06T00:00:00Z'},labels:items.map(item=>({...item.binding,barcode:'AP-P-'+item.binding.parcelId.replace(/-/g,'')}))};const binding=items[0].binding;
 let current={assignmentId:ASSIGNMENT,assignmentVersion:3,...binding,completionVersion:1,state:'NONE',acceptedPodId:null as string|null,deliveredAt:null as string|null};
 const service={detail:jest.fn(async()=>current),pending:jest.fn(async()=>null),captureScope:jest.fn(()=>({requireCurrent:()=>undefined})),sendPhoto:jest.fn(async()=>{current={...current,acceptedPodId:POD};return current;}),complete:jest.fn(async()=>{current={...current,completionVersion:2,state:'DELIVERED',deliveredAt:'2026-12-06T12:00:00Z'};return current;}),retry:jest.fn(async()=>current),reconcile:jest.fn(async()=>current),discardStaged:jest.fn(async()=>undefined)};
 let photo:CapturedPodPhoto|undefined;
 const capture={clear:jest.fn(()=>{photo?.dispose();photo=undefined;}),capture:jest.fn(async()=>{photo=new CapturedPodPhoto({requireCurrent:()=>undefined},{uri:'file:///private/cache/fixture.jpg',size:()=>4,read:async()=>new Uint8Array([255,216,255,217]),remove:()=>undefined},new Uint8Array([255,216,255,217]),{mime:'image/jpeg',bytes:4,sha256:'a'.repeat(64)});return photo;})};
 const typed=service as unknown as CourierDeliveryCompletionService;
 return{load,binding,service,typed,capture,captureFactory:()=>capture as unknown as CourierPodPhotoCapture};
}

describe('POD camera entry', () => {
  const listeners = jest.mocked(AppState.addEventListener);
  beforeEach(() => {
    mockGranted = false;
    mockPermission.mockReset().mockResolvedValue({ granted: true });
    listeners.mockClear();
  });
  afterEach(() => { mockGranted = true; });

  async function openParcel() {
    const f = fixture(2);
    const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding}
      onClose={jest.fn()} captureFactory={f.captureFactory}
      codEvidence={{ due: '125.000 VND', total: 2, otherMissing: 1, refresh: jest.fn() }} />);
    const start = await ui.findByText('Mở camera chụp ảnh POD');
    const event = (name: 'blur' | 'focus' | 'change') => listeners.mock.calls.find(([type]) => type === name)![1];
    return { ...f, ui, start, event };
  }

  it.each(['blur', 'background'])('rejects stale POD shutter and send taps after %s', async cause => {
    mockGranted = true;
    const { ui, service, capture, event } = await openParcel();
    async function interrupt(press: () => void) {
      await act(async () => {
        if (cause === 'blur') { event('blur')('active'); event('focus')('active'); }
        else { event('change')('background'); event('change')('active'); }
        press();
      });
      await act(async () => { press(); });
    }
    const start = () => ui.getByRole('button', { name: /Mở camera chụp ảnh POD/ });
    await interrupt(start().props.onClick);
    expect(service.detail).toHaveBeenCalledTimes(1);
    expect(ui.queryByTestId('delivery-pod-camera')).toBeNull();
    await fireEvent.press(start());
    await fireEvent(await ui.findByTestId('delivery-pod-camera'), 'cameraReady');
    const shutter = () => ui.getByRole('button', { name: 'Chụp ảnh POD' });
    await interrupt(shutter().props.onClick);
    expect(capture.capture).not.toHaveBeenCalled();
    await fireEvent.press(shutter());
    await ui.findByTestId('delivery-pod-preview');
    await interrupt(ui.getByRole('button', { name: 'Chụp lại ảnh POD' }).props.onClick);
    expect(ui.getByTestId('delivery-pod-preview')).toBeOnTheScreen();
    const send = () => ui.getByRole('button', { name: 'Gửi ảnh POD này' });
    await interrupt(send().props.onClick);
    expect(service.sendPhoto).not.toHaveBeenCalled();
    expect(ui.getByTestId('delivery-pod-preview')).toBeOnTheScreen();
    await fireEvent.press(send());
    expect(service.sendPhoto).toHaveBeenCalledTimes(1);
    expect(service.complete).not.toHaveBeenCalled();
  });

  it.each(['blur', 'background'])('requires fresh delivered attestation after %s despite a queued tap', async cause => {
    const f = fixture();
    const original = await f.service.detail();
    f.service.detail.mockResolvedValue({ ...original, acceptedPodId: POD });
    const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding}
      onClose={jest.fn()} captureFactory={f.captureFactory} />);
    const event = (name: 'blur' | 'focus' | 'change') => listeners.mock.calls.find(([type]) => type === name)![1];
    const confirm = () => ui.getByRole('button', { name: 'Xác nhận đã giao kiện' });
    await fireEvent.press(await ui.findByRole('checkbox'));
    expect(confirm()).toBeEnabled();
    const oldConfirm = confirm().props.onClick;
    await act(async () => {
      if (cause === 'blur') { event('blur')('active'); event('focus')('active'); }
      else { event('change')('background'); event('change')('active'); }
      oldConfirm();
    });
    expect(f.service.complete).not.toHaveBeenCalled();
    expect(ui.getByRole('checkbox')).not.toBeChecked();
    expect(confirm()).toBeDisabled();
    await fireEvent.press(ui.getByRole('checkbox'));
    await act(async () => { oldConfirm(); });
    expect(f.service.complete).not.toHaveBeenCalled();
    await fireEvent.press(confirm());
    expect(f.service.complete).toHaveBeenCalledTimes(1);
    expect(f.service.complete).toHaveBeenCalledWith(f.load, f.binding, expect.objectContaining({ acceptedPodId: POD }), true);
  });

  it.each([true, false])('requests permission once while Android is deciding (granted=%s)', async granted => {
    const { ui, start, service, event } = await openParcel();
    let finish!: () => void;
    mockPermission.mockImplementation(() => new Promise(resolve => { finish = () => resolve({ granted }); }));
    const press = ui.getByRole('button', { name: /Mở camera chụp ảnh POD/ }).props.onClick;
    await fireEvent.press(start);
    await act(async () => { press(); });
    expect(mockPermission).toHaveBeenCalledTimes(1);
    expect(service.detail).toHaveBeenCalledTimes(2);
    expect(ui.getByTestId('delivery-pod-permission')).toBeOnTheScreen();
    expect(ui.queryByTestId('delivery-pod-camera')).toBeNull();
    await act(async () => { event('blur')('active'); event('focus')('active'); finish(); });
    expect(ui.queryByTestId('delivery-pod-permission')).toBeNull();
    if (granted) expect(ui.getByTestId('delivery-pod-camera')).toBeOnTheScreen();
    else expect(ui.getByText('Cần quyền camera để chụp ảnh giao hàng.')).toBeOnTheScreen();
    expect(service.sendPhoto).not.toHaveBeenCalled();
  });

  it('requires a new tap after going into the background while waiting for permission', async () => {
    const { ui, start, event, service } = await openParcel();
    let finish!: () => void;
    mockPermission.mockImplementationOnce(() => new Promise(resolve => { finish = () => resolve({ granted: true }); }));
    await fireEvent.press(start);
    await act(async () => { event('change')('background'); event('change')('active'); finish(); });
    expect(ui.queryByTestId('delivery-pod-camera')).toBeNull();
    expect(ui.queryByTestId('delivery-pod-permission')).toBeNull();
    expect(mockPermission).toHaveBeenCalledTimes(1);
    mockGranted = true;
    await fireEvent.press(ui.getByText('Bắt đầu giao'));
    expect(ui.getByTestId('delivery-pod-camera')).toBeOnTheScreen();
    expect(service.detail).toHaveBeenCalledTimes(3);
    expect(service.sendPhoto).not.toHaveBeenCalled();
  });

  it.each(['blur', 'background'])('retires an unfinished parcel check across %s before asking for camera access', async cause => {
    const { ui, start, service, event } = await openParcel();
    const original = await service.detail.mock.results[0].value;
    let finish!: () => void;
    service.detail.mockImplementationOnce(() => new Promise(resolve => { finish = () => resolve(original); }));
    await fireEvent.press(start);
    await act(async () => {
      if (cause === 'blur') { event('blur')('active'); event('focus')('active'); }
      else { event('change')('background'); event('change')('active'); }
      finish();
    });
    expect(mockPermission).not.toHaveBeenCalled();
    expect(ui.queryByTestId('delivery-pod-camera')).toBeNull();
    expect(ui.getByText('Bắt đầu giao')).toBeOnTheScreen();
    expect(service.sendPhoto).not.toHaveBeenCalled();
  });
});

describe('CUR-07 local failure review', () => {

  function reviewFixture() {
    const f = fixture(2);
    const review = {
      reference: { assignmentId: ASSIGNMENT, assignmentVersion: 3, ...f.binding },
      reasons: ['RECIPIENT_ABSENT', 'RECIPIENT_RESCHEDULED', 'REFUSED'] as const,
      onReview: jest.fn(),
    };
    const props = { service: f.typed, load: f.load, binding: f.binding, onClose: jest.fn(),
      captureFactory: f.captureFactory, failureReview: review };
    return { ...f, review, props };
  }

  it('requires a new confirmation after changing reason and only reviews this parcel', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    await fireEvent.press(await ui.findByText('Không giao được kiện'));
    expect(ui.getByText(f.load.labels[0].barcode)).toBeOnTheScreen();
    expect(ui.queryByText(f.load.labels[1].barcode)).toBeNull();
    expect(ui.queryByText('Bắt đầu giao')).toBeNull();
    expect(ui.getAllByRole('radio')).toHaveLength(3);
    const next = () => ui.getByRole('button', { name: 'Kiểm tra trước khi gửi' });
    expect(next()).toBeDisabled();
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận vắng mặt' }));
    expect(ui.queryByRole('checkbox')).toBeNull();
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận xác nhận đang vắng mặt' }));
    await fireEvent.press(ui.getByRole('radio', { name: 'Chưa kiểm tra tại chỗ' }));
    await fireEvent.press(ui.getByRole('checkbox'));
    expect(next()).toBeEnabled();
    await fireEvent.press(ui.getByRole('button', { name: /Sửa lý do/ }));
    expect(next()).toBeDisabled();
    expect(ui.queryByRole('checkbox')).toBeNull();
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận hẹn giao lại' }));
    expect(next()).toBeDisabled();
    expect(ui.queryByRole('checkbox')).toBeNull();
    expect(f.review.onReview).not.toHaveBeenCalled();
    await fireEvent.press(ui.getByRole('button', { name: /Sửa kết quả liên hệ/ }));
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận đề nghị giao vào lúc khác' }));
    expect(next()).toBeDisabled();
    await fireEvent.press(ui.getByRole('checkbox'));
    await fireEvent.press(next());
    expect(f.review.onReview).toHaveBeenCalledWith(f.review.reference, {
      reason: 'RECIPIENT_RESCHEDULED', outcome: 'RECIPIENT_REQUESTED_RESCHEDULE', site: 'NOT_VERIFIED',
    });
    expect(f.capture.capture).not.toHaveBeenCalled();
    expect(f.service.sendPhoto).not.toHaveBeenCalled();
    expect(f.service.complete).not.toHaveBeenCalled();
  });

  it('requires a safe note for OTHER and clears confirmation after any edit', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props}
      failureReview={{ ...f.review, reasons: ['OTHER'] }} />);
    await fireEvent.press(await ui.findByText('Không giao được kiện'));
    for (const name of ['Lý do khác', 'Đã liên hệ nhưng chưa có xác nhận', 'Tình huống khác tại điểm giao'])
      await fireEvent.press(ui.getByRole('radio', { name }));
    const note = ui.getByLabelText('Ghi chú giao thất bại');
    const next = ui.getByRole('button', { name: 'Kiểm tra trước khi gửi' });
    expect(next).toBeDisabled();
    for (const text of ['a'.repeat(251), 'a\nb', '000 000 0000', 'test@example.invalid']) {
      await fireEvent.changeText(note, text);
      expect(ui.queryByRole('checkbox')).toBeNull();
    }
    await fireEvent.changeText(note, 'Lối vào đang sửa');
    await fireEvent.press(ui.getByRole('checkbox'));
    await fireEvent.changeText(note, 'Khu vực đang sửa');
    expect(next).toBeDisabled();
    await fireEvent.press(ui.getByRole('checkbox'));
    await fireEvent.press(next);
    expect(f.review.onReview).toHaveBeenCalledWith(f.review.reference, {
      reason: 'OTHER', outcome: 'REACHED_WITHOUT_CONFIRMATION', site: 'OTHER', note: 'Khu vực đang sửa',
    });
  });

  it('accepts only a valid proposed local time in the upcoming 24 hours without rescheduling the task', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    await fireEvent.press(await ui.findByText('Không giao được kiện'));
    for (const name of ['Người nhận hẹn giao lại', 'Người nhận đề nghị giao vào lúc khác', 'Chưa kiểm tra tại chỗ'])
      await fireEvent.press(ui.getByRole('radio', { name }));
    const clock = jest.spyOn(Date, 'now').mockReturnValue(Date.parse('2026-12-31T16:00:00Z'));
    try {
      const time = ui.getByLabelText('Giờ hẹn đề xuất tại Việt Nam');
      for (const value of ['31/02/2027 01:00', '31/12/2026 23:00', '01/01/2027 23:00']) {
        await fireEvent.changeText(time, value);
        expect(ui.queryByRole('checkbox')).toBeNull();
      }
      await fireEvent.changeText(time, '01/01/2027 09:30');
      await fireEvent.press(ui.getByRole('checkbox'));
      await fireEvent.press(ui.getByText('Kiểm tra trước khi gửi'));
      expect(f.review.onReview).toHaveBeenCalledWith(f.review.reference, {
        reason: 'RECIPIENT_RESCHEDULED', outcome: 'RECIPIENT_REQUESTED_RESCHEDULE', site: 'NOT_VERIFIED',
        proposedAt: '2027-01-01T02:30:00.000Z',
      });
    } finally { clock.mockRestore(); }
  });

  it('keeps NO_ANSWER unchanged and requires explicit on-site evidence for absence', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    await fireEvent.press(await ui.findByText('Không giao được kiện'));
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận vắng mặt' }));
    await fireEvent.press(ui.getByRole('radio', { name: 'Không có người trả lời' }));
    expect(ui.queryByRole('checkbox')).toBeNull();
    const next = () => ui.getByRole('button', { name: 'Kiểm tra trước khi gửi' });
    for (const name of ['Chưa kiểm tra tại chỗ', 'Chỉ thấy cửa đóng', 'Chưa xác định được địa chỉ',
      'Đã xác minh địa chỉ sai', 'Không vào được điểm giao']) {
      await fireEvent.press(ui.getByRole('radio', { name }));
      expect(ui.getByRole('alert')).toBeOnTheScreen();
      expect(next()).toBeDisabled();
      expect(ui.queryByRole('checkbox')).toBeNull();
      await fireEvent.press(ui.getByRole('button', { name: /Sửa kiểm tra tại điểm giao/ }));
    }
    await fireEvent.press(ui.getByRole('radio', { name: /Tôi đã đến đúng nơi/ }));
    expect(next()).toBeDisabled();
    await fireEvent.press(ui.getByRole('checkbox'));
    await fireEvent.press(next());
    expect(f.review.onReview).toHaveBeenCalledTimes(1);
    expect(f.review.onReview).toHaveBeenCalledWith(f.review.reference, {
      outcome: 'NO_ANSWER', reason: 'RECIPIENT_ABSENT', site: 'VERIFIED_ON_SITE_NO_ELIGIBLE_RECIPIENT',
    });
  });

  it('forgets confirmation on cancel or when the owner replaces the available options', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    await fireEvent.press(await ui.findByText('Không giao được kiện'));
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận từ chối nhận hàng' }));
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận xác nhận từ chối' }));
    await fireEvent.press(ui.getByRole('radio', { name: 'Chưa kiểm tra tại chỗ' }));
    await fireEvent.press(ui.getByRole('checkbox'));
    await fireEvent.press(ui.getByText('Quay lại chi tiết kiện'));
    await fireEvent.press(await ui.findByText('Không giao được kiện'));
    expect(ui.queryByRole('checkbox')).toBeNull();
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận vắng mặt' }));
    await ui.rerender(<CourierDeliveryCompletionPanel {...f.props}
      failureReview={{...f.review, reasons: ['REFUSED']}} />);
    expect(ui.queryByRole('radio')).toBeNull();
    expect(f.review.onReview).not.toHaveBeenCalled();
  });

  it('retires a checked failure on Android blur and blocks a late press until a new review', async () => {
    const f = reviewFixture();
    const listeners = jest.mocked(AppState.addEventListener);
    listeners.mockClear();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    const blur = listeners.mock.calls.find(([type]) => type === 'blur')![1];
    const focus = listeners.mock.calls.find(([type]) => type === 'focus')![1];
    await fireEvent.press(await ui.findByText('Không giao được kiện'));
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận từ chối nhận hàng' }));
    await fireEvent.press(ui.getByRole('radio', { name: 'Người nhận xác nhận từ chối' }));
    await fireEvent.press(ui.getByRole('radio', { name: 'Chưa kiểm tra tại chỗ' }));
    await fireEvent.press(ui.getByRole('checkbox'));
    const next = ui.getByRole('button', { name: 'Kiểm tra trước khi gửi' });
    expect(next).toBeEnabled();
    await act(async () => { blur('active'); await fireEvent.press(next); });
    expect(f.review.onReview).not.toHaveBeenCalled();
    expect(ui.queryByRole('checkbox')).toBeNull();
    const change = listeners.mock.calls.find(([type]) => type === 'change')![1];
    await act(async () => { change('active'); });
    await fireEvent.press(ui.getByText('Không giao được kiện'));
    expect(f.service.detail).toHaveBeenCalledTimes(2);
    await act(async () => { change('background'); focus('active'); });
    await fireEvent.press(ui.getByText('Không giao được kiện'));
    expect(f.service.detail).toHaveBeenCalledTimes(2);
    await act(async () => { change('active'); });
    await fireEvent.press(ui.getByText('Không giao được kiện'));
    expect(f.service.detail).toHaveBeenCalledTimes(3);
    expect(ui.getAllByRole('radio')).toHaveLength(3);
    expect(f.review.onReview).not.toHaveBeenCalled();
    expect(f.service.complete).not.toHaveBeenCalled();
  });

  it('does not reopen the failure draft from a detail response interrupted by blur', async () => {
    const f = reviewFixture();
    const listeners = jest.mocked(AppState.addEventListener);
    listeners.mockClear();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    const open = await ui.findByText('Không giao được kiện');
    const original = await f.service.detail.mock.results[0].value;
    let finish!: () => void;
    f.service.detail.mockImplementationOnce(() => new Promise(resolve => { finish = () => resolve(original); }));
    await fireEvent.press(open);
    const blur = listeners.mock.calls.find(([type]) => type === 'blur')![1];
    const focus = listeners.mock.calls.find(([type]) => type === 'focus')![1];
    await act(async () => { blur('active'); focus('active'); finish(); });
    expect(ui.queryAllByRole('radio')).toHaveLength(0);
    expect(ui.getByText('Bắt đầu giao')).toBeOnTheScreen();
    expect(f.review.onReview).not.toHaveBeenCalled();
  });

  it('requires an exact current offer even for an undelivered parcel', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} failureReview={undefined} />);
    await ui.findByText('Bắt đầu giao');
    expect(ui.queryByText('Không giao được kiện')).toBeNull();
    for (const offer of [
      { ...f.review, reasons: [] as const },
      { ...f.review, reasons: ['REFUSED', 'REFUSED'] as const },
      { ...f.review, reference: { ...f.review.reference, parcelId: f.load.labels[1].parcelId } },
      { ...f.review, reference: { ...f.review.reference, assignmentVersion: 4 } },
      { ...f.review, reference: { ...f.review.reference, shipmentId: POD } },
    ]) {
      await ui.rerender(<CourierDeliveryCompletionPanel {...f.props} failureReview={offer} />);
      expect(ui.queryByText('Không giao được kiện')).toBeNull();
    }
  });

  it('checks for a newly accepted POD on entry even when the detail originally had none', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    const open = await ui.findByText('Không giao được kiện');
    await f.service.sendPhoto();
    await fireEvent.press(open);
    await ui.findByText('Xác nhận đã giao kiện');
    expect(ui.queryByRole('radio')).toBeNull();
    expect(f.review.onReview).not.toHaveBeenCalled();
  });

  it('keeps the pending confirmation recoverable instead of opening another outcome', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    const open = await ui.findByText('Không giao được kiện');
    jest.mocked(f.typed.pending).mockResolvedValue({
      kind: 'COMPLETE', reference: f.review.reference, input: { podId: POD, delivered: true },
      accountId: ACCOUNT, origin: 'https://localhost:5743', idempotencyKey: '77777777-7777-4777-8777-777777777777',
    });
    await fireEvent.press(open);
    await ui.findByText('Kiểm tra kết quả giao hàng trên máy chủ');
    expect(ui.queryByRole('radio')).toBeNull();
    expect(ui.queryByText('Không giao được kiện')).toBeNull();
    expect(f.review.onReview).not.toHaveBeenCalled();
  });

  it('keeps failure unavailable during capture and after the server accepts POD while state is NONE', async () => {
    const f = reviewFixture();
    const ui = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    await ui.findByText('Không giao được kiện');
    await fireEvent.press(ui.getByText('Bắt đầu giao'));
    await ui.findByTestId('delivery-pod-camera');
    expect(ui.queryByText('Không giao được kiện')).toBeNull();
    await ui.unmount();
    await f.service.sendPhoto();
    const accepted = await render(<CourierDeliveryCompletionPanel {...f.props} />);
    await accepted.findByText('Xác nhận đã giao kiện');
    expect(accepted.queryByText('Không giao được kiện')).toBeNull();
  });
});

it.each(['parcelId', 'shipmentId', 'assignmentId', 'assignmentVersion'] as const)(
  'hides recovery actions for a saved delivery with a different %s',
  async field => {
    const f = fixture(2);
    const reference = { assignmentId: ASSIGNMENT, assignmentVersion: 3, ...f.binding };
    const different = field === 'assignmentVersion' ? 4 : f.load.labels[1].parcelId;
    (f.service.pending as jest.Mock).mockResolvedValue({
      kind: 'COMPLETE', reference: { ...reference, [field]: different }, input: { podId: POD, delivered: true },
    });
    const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load}
      binding={f.binding} onClose={() => undefined} captureFactory={f.captureFactory} />);
    await ui.findByText('Máy chủ chưa ghi nhận giao kiện hoặc ảnh POD được chấp nhận.');
    expect(ui.queryByText('Gửi lại đúng yêu cầu giao hàng đã lưu')).toBeNull();
    expect(ui.queryByText('Gửi lại xác nhận đã giao kiện')).toBeNull();
    expect(ui.queryByText('Kiểm tra kết quả giao hàng trên máy chủ')).toBeNull();
    expect(ui.queryByText('Mở camera chụp ảnh POD')).toBeNull();
    expect(ui.getByText(/Quay lại danh sách để kiểm tra yêu cầu đã lưu/)).toBeTruthy();
    expect(f.service.retry).not.toHaveBeenCalled();
    expect(f.service.complete).not.toHaveBeenCalled();
  },
);

it('keeps the selected parcel and capture actions together when the media lays out before its buttons', async () => {
  const f = fixture(2);
  const revealPod = jest.fn();
  const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding}
    onClose={() => undefined} captureFactory={f.captureFactory} revealPod={revealPod} />);
  const policy = /Ảnh được giữ riêng trong 7 ngày/;
  const status = 'Máy chủ chưa ghi nhận giao kiện hoặc ảnh POD được chấp nhận.';
  const parcel = f.load.labels[0].barcode;
  await ui.findByText(status);
  expect(ui.getByText(policy)).toBeOnTheScreen();
  await fireEvent.press(ui.getByText('Mở camera chụp ảnh POD'));
  const camera = await ui.findByTestId('delivery-pod-camera');
  await fireEvent(camera, 'layout', { nativeEvent: { layout: { height: 240 } } });
  await fireEvent(camera, 'cameraReady');
  revealPod.mockClear();
  await fireEvent(ui.getByRole('button', { name: 'Chụp ảnh POD' }), 'layout',
    { nativeEvent: { layout: { height: 48 } } });
  expect(revealPod).toHaveBeenCalledTimes(1);
  expect(ui.getByText(parcel)).toBeOnTheScreen();
  expect(ui.queryByText(f.load.labels[1].barcode)).toBeNull();
  expect(ui.getAllByText(/Chụp ảnh POD|Ảnh được giữ riêng|Máy chủ chưa/).map(node => node.props.children))
    .toEqual(['Chụp ảnh POD', status, expect.stringMatching(policy)]);

  await fireEvent.press(ui.getByText('Chụp ảnh POD'));
  await ui.findByTestId('delivery-pod-preview');
  revealPod.mockClear();
  await fireEvent(ui.getByRole('button', { name: 'Chụp lại ảnh POD' }), 'layout',
    { nativeEvent: { layout: { height: 48 } } });
  expect(revealPod).toHaveBeenCalledTimes(1);
  expect(ui.getAllByText(/Gửi ảnh POD này|Chụp lại ảnh POD|Ảnh được giữ riêng|Máy chủ chưa/).map(node => node.props.children))
    .toEqual(['Gửi ảnh POD này', 'Chụp lại ảnh POD', status, expect.stringMatching(policy)]);
  expect(f.service.sendPhoto).not.toHaveBeenCalled();
  expect(f.service.complete).not.toHaveBeenCalled();
});

it('reveals the parcel and POD actions when the camera or preview opens, without sending a photo', async () => {
  const f = fixture();
  const revealPod = jest.fn();
  const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding}
    onClose={() => undefined} captureFactory={f.captureFactory} revealPod={revealPod} />);
  await fireEvent.press(await ui.findByText('Mở camera chụp ảnh POD'));
  const camera = await ui.findByTestId('delivery-pod-camera');
  await fireEvent(camera, 'layout', { nativeEvent: { layout: { height: 240 } } });
  expect(revealPod).toHaveBeenCalledTimes(1);
  await fireEvent(camera, 'cameraReady');
  await fireEvent.press(ui.getByText('Chụp ảnh POD'));
  const preview = await ui.findByTestId('delivery-pod-preview');
  await fireEvent(preview, 'layout', { nativeEvent: { layout: { height: 240 } } });
  expect(revealPod).toHaveBeenCalledTimes(2);
  await fireEvent.press(ui.getByText('Chụp lại ảnh POD'));
  await fireEvent(await ui.findByTestId('delivery-pod-camera'), 'layout', { nativeEvent: { layout: { height: 240 } } });
  expect(revealPod).toHaveBeenCalledTimes(3);
  expect(f.service.sendPhoto).not.toHaveBeenCalled();
  expect(f.service.complete).not.toHaveBeenCalled();
});

it.each([0, 1])('updates COD progress from the accepted photo without completing the parcel (%i others missing)', async otherMissing => {
  const f = fixture(2);
  const next = jest.fn(), refresh = jest.fn();
  const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding}
    captureFactory={f.captureFactory} onClose={() => undefined}
    codEvidence={{ due: '125.000 VND', total: 2, otherMissing, next, refresh }} />);
  await ui.findByText(`Đã nhận ảnh của ${1 - otherMissing}/2 kiện`);
  expect(ui.queryByText('Mở kiện tiếp theo cần ảnh')).toBeNull();
  await fireEvent.press(ui.getByText('Mở camera chụp ảnh POD'));
  await fireEvent(await ui.findByTestId('delivery-pod-camera'), 'cameraReady');
  await fireEvent.press(ui.getByText('Chụp ảnh POD'));
  await ui.findByTestId('delivery-pod-preview');
  expect(ui.queryByText('Mở kiện tiếp theo cần ảnh')).toBeNull();
  await fireEvent.press(ui.getByText('Gửi ảnh POD này'));
  await ui.findByText(`Đã nhận ảnh của ${2 - otherMissing}/2 kiện`);
  expect(ui.queryByText('Xác nhận đã giao kiện')).toBeNull();
  expect(ui.queryByText('Xác nhận giao hàng và thu hộ')).toBeNull();
  expect(f.service.complete).not.toHaveBeenCalled();
  expect(f.service.sendPhoto).toHaveBeenCalledTimes(1);
  if (otherMissing) {
    await fireEvent.press(ui.getByText('Mở kiện tiếp theo cần ảnh'));
    expect(next).toHaveBeenCalledTimes(1);
    expect(refresh).not.toHaveBeenCalled();
  } else {
    expect(ui.queryByText('Mở kiện tiếp theo cần ảnh')).toBeNull();
    await fireEvent.press(ui.getByText('Kiểm tra ảnh của cả đơn'));
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(next).not.toHaveBeenCalled();
  }
});

async function interruptedUpload() {
  const f = fixture();
  const reference = { assignmentId: ASSIGNMENT, assignmentVersion: 3, ...f.binding };
  const saved = { kind: 'UPLOAD', reference, input: { podId: POD } };
  const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load}
    binding={f.binding} onClose={() => undefined} captureFactory={f.captureFactory} />);
  await fireEvent.press(await ui.findByText('Mở camera chụp ảnh POD'));
  await fireEvent(await ui.findByTestId('delivery-pod-camera'), 'cameraReady');
  await fireEvent.press(ui.getByText('Chụp ảnh POD'));
  await ui.findByTestId('delivery-pod-preview');
  f.capture.clear.mockClear();
  f.service.sendPhoto.mockImplementationOnce(async () => {
    (f.service.pending as jest.Mock).mockResolvedValue(saved);
    throw new Error('lost response');
  });
  await fireEvent.press(ui.getByText('Gửi ảnh POD này'));
  await ui.findByText(/Chưa thể xác minh kết quả/);
  return { f, ui, saved };
}

it.each(['retry', 'reconcile'] as const)('retires the upload warning and shows one accepted status after %s', async method => {
  const { f, ui, saved } = await interruptedUpload();
  f.service[method].mockImplementationOnce(async () => {
    f.service.pending.mockResolvedValue(null);
    return { ...await f.service.detail(), acceptedPodId: POD };
  });
  await fireEvent.press(ui.getByText(method === 'retry'
    ? 'Gửi lại đúng yêu cầu giao hàng đã lưu' : 'Kiểm tra kết quả giao hàng trên máy chủ'));
  expect(await ui.findByRole('checkbox')).not.toBeChecked();
  expect(ui.queryByText(/Chưa thể xác minh kết quả/)).toBeNull();
  expect(ui.getAllByText(/Máy chủ đã chấp nhận ảnh POD/)).toHaveLength(1);
  expect(ui.getByText('Xác nhận đã giao kiện')).toBeDisabled();
  expect(f.capture.clear).toHaveBeenCalledTimes(1);
  expect(f.service[method]).toHaveBeenCalledWith(saved);
  expect(f.service.sendPhoto).toHaveBeenCalledTimes(1);
  expect(f.service.complete).not.toHaveBeenCalled();
});

it('never offers the interrupted upload preview as a replacement when the server has no accepted POD', async () => {
  const { f, ui, saved } = await interruptedUpload();
  await fireEvent.press(ui.getByText('Kiểm tra kết quả giao hàng trên máy chủ'));
  expect(f.service.reconcile).toHaveBeenCalledWith(saved);
  expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
  expect(ui.queryByText('Gửi ảnh thay thế')).toBeNull();
  expect(await ui.findByText('Mở camera chụp ảnh POD')).toBeOnTheScreen();
  expect(ui.getByText('Gửi lại đúng yêu cầu giao hàng đã lưu')).toBeOnTheScreen();
  expect(ui.queryByRole('checkbox')).toBeNull();
  expect(f.capture.clear).toHaveBeenCalledTimes(1);
  expect(f.service.retry).not.toHaveBeenCalled();
  expect(f.service.sendPhoto).toHaveBeenCalledTimes(1);
  expect(f.service.complete).not.toHaveBeenCalled();
});

async function replacementPreview() {
  const { f, ui, saved } = await interruptedUpload();
  await fireEvent.press(ui.getByText('Kiểm tra kết quả giao hàng trên máy chủ'));
  await fireEvent.press(await ui.findByText('Mở camera chụp ảnh POD'));
  await fireEvent(await ui.findByTestId('delivery-pod-camera'), 'cameraReady');
  await fireEvent.press(ui.getByText('Chụp ảnh POD'));
  await ui.findByText('Gửi ảnh thay thế');
  f.capture.clear.mockClear();
  return { f, ui, saved };
}

it.each(['recovery denial', 'parcel no longer visible'] as const)(
  'retires the replacement photo but preserves the original journal after %s', async reason => {
    const { f, ui, saved } = await replacementPreview();
    if (reason === 'recovery denial') {
      f.service.reconcile.mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'FORBIDDEN' }));
      await fireEvent.press(ui.getByText('Kiểm tra kết quả giao hàng trên máy chủ'));
      await ui.findByText(/Bạn chưa có quyền xác nhận/);
    } else {
      f.service.detail.mockRejectedValueOnce(new CourierApiError({ status: 404, code: 'RESOURCE_NOT_FOUND' }));
      await fireEvent.press(ui.getByText('Làm mới trạng thái giao kiện'));
      await ui.findByText(/Phân công hoặc trạng thái kiện đã thay đổi/);
    }
    expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
    expect(ui.queryByText('Gửi ảnh thay thế')).toBeNull();
    expect(ui.queryByText('Mở camera chụp ảnh POD')).toBeNull();
    expect(f.capture.clear).toHaveBeenCalledTimes(1);
    expect(await f.service.pending()).toEqual(saved);
    await fireEvent.press(ui.getByText('Làm mới trạng thái giao kiện'));
    expect(await ui.findByText('Mở camera chụp ảnh POD')).toBeOnTheScreen();
    expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
    expect(f.service.sendPhoto).toHaveBeenCalledTimes(1);
    expect(f.service.retry).not.toHaveBeenCalled();
    expect(f.service.complete).not.toHaveBeenCalled();
  },
);

it('disposes a late camera file when recovery loses access during capture', async () => {
  const f = fixture();
  const reference = { assignmentId: ASSIGNMENT, assignmentVersion: 3, ...f.binding };
  const saved = { kind: 'UPLOAD', reference, input: { podId: POD } };
  (f.service.pending as jest.Mock).mockResolvedValue(saved);
  let finish!: (uri: string) => void;
  const shot = new Promise<string>(resolve => { finish = resolve; });
  const remove = jest.fn();
  const read = jest.fn(async () => new Uint8Array([255, 216, 255, 217]));
  const capture = new CourierPodPhotoCapture({
    capture: () => shot,
    adoptCaptured: uri => ({ uri, size: () => 4, read, remove }),
    sha256: async () => 'a'.repeat(64),
  });
  const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding}
    onClose={() => undefined} captureFactory={() => capture} />);
  await fireEvent.press(await ui.findByText('Mở camera chụp ảnh POD'));
  await fireEvent(await ui.findByTestId('delivery-pod-camera'), 'cameraReady');
  await fireEvent.press(ui.getByText('Chụp ảnh POD'));
  f.service.reconcile.mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'FORBIDDEN' }));
  await fireEvent.press(ui.getByText('Kiểm tra kết quả giao hàng trên máy chủ'));
  await ui.findByText(/Bạn chưa có quyền xác nhận/);
  await act(async () => { finish('file:///private/cache/late.jpg'); });
  expect(remove).toHaveBeenCalledTimes(1);
  expect(read).not.toHaveBeenCalled();
  expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
  expect(ui.queryByTestId('delivery-pod-camera')).toBeNull();
  expect(f.service.sendPhoto).not.toHaveBeenCalled();
  expect(await f.service.pending()).toEqual(saved);
});

it('cleans the unsent replacement on a normal refresh without clearing the upload journal', async () => {
  const { f, ui, saved } = await replacementPreview();
  f.service.detail.mockResolvedValueOnce({ ...await f.service.detail(), acceptedPodId: POD });
  await fireEvent.press(ui.getByText('Làm mới trạng thái giao kiện'));
  await ui.findByText(/Máy chủ đã chấp nhận ảnh POD/);
  expect(f.capture.clear).toHaveBeenCalledTimes(1);
  expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
  expect(await f.service.pending()).toEqual(saved);
  expect(ui.queryByRole('checkbox')).toBeNull();
  expect(f.service.complete).not.toHaveBeenCalled();
});

it('retires an unsent replacement preview when the original upload is confirmed on readback', async () => {
  const { f, ui } = await replacementPreview();
  f.service.reconcile.mockImplementationOnce(async () => {
    f.service.pending.mockResolvedValue(null);
    return { ...await f.service.detail(), acceptedPodId: POD };
  });
  await fireEvent.press(ui.getByText('Kiểm tra kết quả giao hàng trên máy chủ'));
  expect(await ui.findByRole('checkbox')).not.toBeChecked();
  expect(f.capture.clear).toHaveBeenCalledTimes(1);
  expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
  expect(ui.queryByText('Gửi ảnh thay thế')).toBeNull();
  expect(f.service.sendPhoto).toHaveBeenCalledTimes(1);
  expect(f.service.retry).not.toHaveBeenCalled();
  expect(f.service.complete).not.toHaveBeenCalled();
});

it('keeps recovery available after a denied retry without showing accepted evidence', async () => {
  const { f, ui, saved } = await interruptedUpload();
  f.service.retry.mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'FORBIDDEN' }));
  await fireEvent.press(ui.getByText('Gửi lại đúng yêu cầu giao hàng đã lưu'));
  expect(await ui.findByText(/Bạn chưa có quyền xác nhận/)).toBeOnTheScreen();
  expect(ui.queryByText(/Máy chủ đã chấp nhận ảnh POD/)).toBeNull();
  expect(ui.queryByRole('checkbox')).toBeNull();
  expect(ui.getByText('Kiểm tra kết quả giao hàng trên máy chủ')).toBeOnTheScreen();
  expect(f.service.retry).toHaveBeenCalledWith(saved);
  expect(f.service.complete).not.toHaveBeenCalled();
});

async function captureWithRemovalFailure() {
  const f = fixture();
  const remove = jest.fn().mockImplementationOnce(() => { throw new Error('private local failure'); });
  const capture = new CourierPodPhotoCapture({
    capture: async () => 'file:///private/cache/fixture.jpg',
    adoptCaptured: uri => ({ uri, size: () => 4, read: async () => new Uint8Array([255, 216, 255, 217]), remove }),
    sha256: async () => 'a'.repeat(64),
  });
  const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding}
    onClose={() => undefined} captureFactory={() => capture} />);
  await fireEvent.press(await ui.findByText('Mở camera chụp ảnh POD'));
  await fireEvent(await ui.findByTestId('delivery-pod-camera'), 'cameraReady');
  await fireEvent.press(ui.getByText('Chụp ảnh POD'));
  await ui.findByTestId('delivery-pod-preview');
  return { ui, remove, service: f.service };
}

it('retires a closed preview on retake and retries only the failed local cleanup', async () => {
  const { ui, remove, service } = await captureWithRemovalFailure();
  await fireEvent.press(ui.getByText('Chụp lại ảnh POD'));
  expect(await ui.findByText(/Chưa thể xóa ảnh tạm/)).toBeOnTheScreen();
  expect(ui.queryByText(/private local failure/)).toBeNull();
  expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
  expect(ui.queryByTestId('delivery-pod-camera')).toBeNull();
  expect(ui.queryByText('Gửi ảnh POD này')).toBeNull();
  expect(ui.queryByText('Mở camera chụp ảnh POD')).toBeNull();
  expect(remove).toHaveBeenCalledTimes(1);
  await fireEvent.press(ui.getByText('Thử xóa lại ảnh tạm'));
  expect(remove).toHaveBeenCalledTimes(2);
  expect(ui.queryByText(/Chưa thể xóa ảnh tạm/)).toBeNull();
  await fireEvent.press(ui.getByText('Mở camera chụp ảnh POD'));
  expect(await ui.findByTestId('delivery-pod-camera')).toBeOnTheScreen();
  expect(service.sendPhoto).not.toHaveBeenCalled();
  expect(service.complete).not.toHaveBeenCalled();
});

it('keeps server acceptance separate from a failed local cleanup and never resends on cleanup retry', async () => {
  const { ui, remove, service } = await captureWithRemovalFailure();
  await fireEvent.press(ui.getByText('Gửi ảnh POD này'));
  expect(await ui.findByText(/Máy chủ đã chấp nhận ảnh POD/)).toBeOnTheScreen();
  expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
  expect(ui.queryByText('Gửi ảnh POD này')).toBeNull();
  expect(ui.getByText('Xác nhận đã giao kiện')).toBeDisabled();
  expect(remove).toHaveBeenCalledTimes(1);
  await fireEvent.press(ui.getByText('Thử xóa lại ảnh tạm'));
  expect(remove).toHaveBeenCalledTimes(2);
  expect(ui.queryByText(/Chưa thể xóa ảnh tạm/)).toBeNull();
  expect(ui.getByRole('checkbox')).not.toBeChecked();
  expect(service.sendPhoto).toHaveBeenCalledTimes(1);
  expect(service.complete).not.toHaveBeenCalled();
});

it('reads a destination only on demand and hides it on background, refresh and denial', async () => {
  const f = fixture();
  const address = { addressLine: 'Điểm giao thử', locality: 'Phường thử', administrativeArea: 'Tỉnh thử' };
  const destination = jest.fn(async () => ({ detail: await f.service.detail(), deliveryAddress: address }));
  Object.assign(f.service, { destination });
  const listeners = jest.mocked(AppState.addEventListener);
  listeners.mockClear();
  try {
    const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load}
      binding={f.binding} onClose={() => undefined} captureFactory={f.captureFactory} />);
    const show = 'Xem địa chỉ giao';
    await ui.findByText(show);
    expect(destination).not.toHaveBeenCalled();
    const change = listeners.mock.calls.find(([type]) => type === 'change')![1];
    await fireEvent.press(ui.getByText(show));
    expect(await ui.findByText(address.addressLine)).toBeOnTheScreen();
    expect(destination).toHaveBeenCalledWith(f.load, f.binding);
    await act(async () => { change('background'); });
    expect(ui.queryByText(address.addressLine)).toBeNull();
    await act(async () => { change('active'); });
    expect(ui.queryByText(address.addressLine)).toBeNull();
    await fireEvent.press(ui.getByText(show));
    await fireEvent.press(await ui.findByText('Làm mới trạng thái giao kiện'));
    expect(ui.queryByText(address.addressLine)).toBeNull();
    destination.mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'FORBIDDEN' }));
    await fireEvent.press(await ui.findByText(show));
    expect(await ui.findByText(/chưa có quyền xác nhận/)).toBeOnTheScreen();
    expect(ui.queryByText(show)).toBeNull();
    expect(ui.queryByText(address.addressLine)).toBeNull();
    expect(ui.queryByText('Bắt đầu giao')).toBeNull();
    expect(f.service.complete).not.toHaveBeenCalled();
  } finally { listeners.mockClear(); }
});

it.each(['lost access', 'delivered elsewhere', 'accepted elsewhere', 'new pending request'])(
  'checks current status before starting capture when the parcel has %s',
  async change => {
    const f = fixture();
    const ui = await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load}
      binding={f.binding} onClose={() => undefined} captureFactory={f.captureFactory} />);
    const start = await ui.findByRole('button', { name: /Bắt đầu giao/ });
    if (change === 'lost access') {
      f.service.detail.mockRejectedValueOnce(new CourierApiError({ status: 403, code: 'FORBIDDEN' }));
    } else if (change === 'new pending request') {
      (f.service.pending as jest.Mock).mockResolvedValue({
        kind: 'UPLOAD', reference: { assignmentId: ASSIGNMENT, assignmentVersion: 3, ...f.binding }, input: { podId: POD },
      });
    } else {
      const accepted = { ...await f.service.detail(), acceptedPodId: POD };
      f.service.detail.mockResolvedValueOnce(change === 'accepted elsewhere' ? accepted : {
        ...accepted, completionVersion: 2, state: 'DELIVERED', deliveredAt: '2026-12-06T12:00:00Z',
      });
    }
    await fireEvent.press(start);
    const outcome = change === 'lost access' ? /chưa có quyền xác nhận/
      : change === 'delivered elsewhere' ? /Máy chủ đã ghi nhận giao kiện lúc/
      : change === 'accepted elsewhere' ? /Máy chủ đã chấp nhận ảnh POD/
      : /Có yêu cầu giao hàng cần kiểm tra kết quả/;
    expect(await ui.findByText(outcome)).toBeOnTheScreen();
    expect(ui.queryByText('Bắt đầu giao')).toBeNull();
    expect(ui.queryByTestId('delivery-pod-camera')).toBeNull();
    expect(f.service.sendPhoto).not.toHaveBeenCalled();
    expect(f.service.complete).not.toHaveBeenCalled();
    expect(f.service.retry).not.toHaveBeenCalled();
  },
);

it('captures and previews a photo, waits for actual accepted POD and requires separate explicit delivered attestation',async()=>{
 const f=fixture(),ui=await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding} onClose={()=>undefined} captureFactory={f.captureFactory}/>);
 await fireEvent.press(await ui.findByText('Mở camera chụp ảnh POD'));const camera=await ui.findByTestId('delivery-pod-camera');await fireEvent(camera,'cameraReady');await fireEvent.press(ui.getByText('Chụp ảnh POD'));await ui.findByTestId('delivery-pod-preview');expect(f.capture.capture).toHaveBeenCalledTimes(1);expect(f.service.sendPhoto).not.toHaveBeenCalled();
 await fireEvent.press(ui.getByText('Gửi ảnh POD này'));const checkbox=await ui.findByRole('checkbox');expect(f.service.sendPhoto).toHaveBeenCalledWith(f.load,f.binding,expect.any(CapturedPodPhoto));expect(f.service.complete).not.toHaveBeenCalled();
 await fireEvent.press(ui.getByText('Xác nhận đã giao kiện'));expect(f.service.complete).not.toHaveBeenCalled();await fireEvent.press(checkbox);await fireEvent.press(ui.getByText('Xác nhận đã giao kiện'));await ui.findByText(/Máy chủ đã ghi nhận giao kiện lúc/);expect(f.service.complete).toHaveBeenCalledWith(f.load,f.binding,expect.objectContaining({state:'NONE',acceptedPodId:POD}),true);expect(ui.queryByTestId('delivery-pod-camera')).toBeNull();expect(ui.queryByTestId('delivery-pod-preview')).toBeNull();
});
it('offers explicit photo replacement for the same unaccepted Parcel and uses the replacement service',async()=>{
 const f=fixture();
 const expected = { kind: 'UPLOAD', reference: { assignmentId: ASSIGNMENT, assignmentVersion: 3, ...f.binding }, input: { podId: POD } };
 (f.service.pending as jest.Mock).mockResolvedValue(expected);
 const replacement=jest.fn(async()=>{(f.service.pending as jest.Mock).mockResolvedValue(null);return{assignmentId:ASSIGNMENT,assignmentVersion:3,...f.binding,completionVersion:1,state:'NONE',acceptedPodId:POD,deliveredAt:null};});Object.assign(f.service,{replacePhoto:replacement});
 const ui=await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding} onClose={()=>undefined} captureFactory={f.captureFactory}/>);
 await fireEvent.press(await ui.findByText('Mở camera chụp ảnh POD'));await fireEvent(await ui.findByTestId('delivery-pod-camera'),'cameraReady');await fireEvent.press(ui.getByText('Chụp ảnh POD'));await ui.findByTestId('delivery-pod-preview');await fireEvent.press(ui.getByText('Gửi ảnh thay thế'));await ui.findByRole('checkbox');expect(replacement).toHaveBeenCalledWith(f.load,f.binding,expect.any(CapturedPodPhoto),expected);expect(f.service.sendPhoto).not.toHaveBeenCalled();expect(f.service.complete).not.toHaveBeenCalled();
});
it('ignores a late journal read from a previous service after changing session', async () => {
  const previous = fixture();
  const current = fixture();
  let finish!: (value: unknown) => void;
  const delayed = new Promise(resolve => { finish = resolve; });
  (previous.service.pending as jest.Mock).mockReturnValueOnce(delayed);
  const ui = await render(<CourierDeliveryCompletionRecovery service={previous.typed} />);
  await ui.rerender(<CourierDeliveryCompletionRecovery service={current.typed} />);
  await act(async () => {
    finish({ kind: 'COMPLETE', input: { podId: POD, delivered: true } });
    await delayed;
  });
  expect(ui.queryByText('Gửi lại xác nhận đã giao kiện')).toBeNull();
  expect(ui.queryByText('Kiểm tra kết quả giao hàng trên máy chủ')).toBeNull();
  expect(current.service.retry).not.toHaveBeenCalled();
});

it('restores pending work on Home without fabricating delivery or automatically submitting it',async()=>{
 const f=fixture();(f.service.pending as jest.Mock).mockResolvedValue({kind:'UPLOAD',input:{podId:POD}});
 const ui=await render(<CourierDeliveryCompletionRecovery service={f.typed}/>);await ui.findByText('Có yêu cầu giao hàng cần kiểm tra kết quả.');expect(f.service.retry).not.toHaveBeenCalled();expect(f.service.complete).not.toHaveBeenCalled();
 await fireEvent.press(ui.getByText('Kiểm tra kết quả giao hàng trên máy chủ'));await ui.findByText('Máy chủ chưa ghi nhận giao kiện hoặc ảnh POD được chấp nhận.');expect(f.service.reconcile).toHaveBeenCalledTimes(1);expect(f.service.retry).not.toHaveBeenCalled();expect(ui.queryByText('Bỏ ảnh chưa gửi')).toBeNull();
});
it('keeps unavailable source distinct from NONE and never exposes capture or delivered controls on denial',async()=>{
 for(const status of [403,503]){
  const f=fixture();f.service.detail.mockRejectedValueOnce(new CourierApiError({status,code:status===403?'AUTHORITY_REQUIRED':'SOURCE_UNAVAILABLE'}));
  const ui=await render(<CourierDeliveryCompletionPanel service={f.typed} load={f.load} binding={f.binding} onClose={()=>undefined} captureFactory={f.captureFactory}/>);await ui.findByRole('alert');expect(ui.queryByText('Mở camera chụp ảnh POD')).toBeNull();expect(ui.queryByText('Xác nhận đã giao kiện')).toBeNull();expect(f.service.complete).not.toHaveBeenCalled();await ui.unmount();
 }
});
it('opens a read-only parcel check and offers no delivery action when Station release is unverified', async () => {
  const f = fixture(2);
  const { id, siteId, courierId, version, state, updatedAt, items } = f.load.assignment;
  const assignments = {
    onDeliveryScopeChange: () => () => {},
    list: async () => ({
      items: [{ id, siteId, courierId, version, state, updatedAt, parcelCount: items.length }],
      nextAfter: null,
    }),
    detail: async () => f.load,
  };
  f.service.detail.mockRejectedValueOnce(new CourierApiError({ status: 409, code: 'CONFLICT' }));
  const ui = await render(<CourierDeliveryAssignmentsPanel
    service={assignments as unknown as CourierDeliveryAssignmentService}
    completionService={f.typed}
    accountId={ACCOUNT}
    securityVersion={1}
    sites={[{ id: SITE, name: 'Destination', code: 'DEST', type: 'STATION', version: 1 }]}
    refreshSequence={0}
  />);
  await fireEvent.press(await ui.findByTestId(`delivery-assignment-${id}`));
  const second = await ui.findByRole('button', { name: 'Xem chi tiết kiện 2' });
  expect(ui.queryByText(/^Giao kiện \d+$/)).toBeNull();
  expect(f.service.detail).not.toHaveBeenCalled();
  await fireEvent.press(second);
  expect(await ui.findByText(/Phân công hoặc trạng thái kiện đã thay đổi/)).toBeOnTheScreen();
  expect(f.service.detail).toHaveBeenCalledWith(f.load, items[1].binding);
  expect(ui.queryByText('Giao kiện và ảnh POD')).toBeNull();
  expect(ui.queryByText('Bắt đầu giao')).toBeNull();
  expect(ui.queryByText('Xem địa chỉ giao')).toBeNull();
  expect(ui.queryByText('Mở camera chụp ảnh POD')).toBeNull();
  expect(ui.queryByText('Xác nhận đã giao kiện')).toBeNull();
  expect(f.service.sendPhoto).not.toHaveBeenCalled();
  expect(f.service.complete).not.toHaveBeenCalled();
  await fireEvent.press(ui.getByText('Quay lại danh sách kiện'));
  expect(ui.getByRole('button', { name: 'Xem chi tiết kiện 1' })).toBeOnTheScreen();
});

it('selects one exact Parcel from the genuine full201 load without truncating the completion service binding',async()=>{
 const f=fixture(201),assignments={onDeliveryScopeChange:()=>()=>{},list:async()=>({items:[{id:ASSIGNMENT,siteId:SITE,courierId:ACCOUNT,version:3,parcelCount:201,updatedAt:f.load.assignment.updatedAt}],nextAfter:null}),detail:async()=>f.load};
 const ui=await render(<CourierDeliveryAssignmentsPanel service={assignments as unknown as CourierDeliveryAssignmentService} completionService={f.typed} accountId={ACCOUNT} securityVersion={1} sites={[{id:SITE,name:'Destination',code:'DEST',type:'STATION',version:1}]} refreshSequence={0}/>);
 await fireEvent.press(await ui.findByTestId('delivery-assignment-'+ASSIGNMENT));await fireEvent.press(await ui.findByText('Xem chi tiết kiện 1'));await ui.findByTestId('courier-delivery-completion');expect(f.service.detail).toHaveBeenCalledWith(expect.objectContaining({assignment:expect.objectContaining({items:expect.arrayContaining([f.load.assignment.items[200]])})}),f.binding);expect(ui.queryByText('Hiển thị thêm kiện (25/201)')).toBeNull();
});

it('shows recorded delivery without a contradictory pickup status in the assignment panel', async () => {
  const f = fixture();
  const { id, siteId, courierId, version, state, updatedAt, items } = f.load.assignment;
  const assignments = {
    onDeliveryScopeChange: () => () => {},
    list: async () => ({
      items: [{ id, siteId, courierId, version, state, updatedAt, parcelCount: items.length }],
      nextAfter: null,
    }),
    detail: async () => f.load,
  };
  f.service.detail.mockResolvedValue({
    assignmentId: ASSIGNMENT,
    assignmentVersion: f.load.assignment.version,
    ...f.binding,
    completionVersion: 2,
    state: 'DELIVERED',
    acceptedPodId: POD,
    deliveredAt: '2026-12-06T12:00:00Z',
  });
  const ui = await render(<CourierDeliveryAssignmentsPanel
    service={assignments as unknown as CourierDeliveryAssignmentService}
    completionService={f.typed}
    accountId={ACCOUNT}
    securityVersion={1}
    sites={[{ id: SITE, name: 'Destination', code: 'DEST', type: 'STATION', version: 1 }]}
    refreshSequence={0}
  />);
  await fireEvent.press(await ui.findByTestId(`delivery-assignment-${ASSIGNMENT}`));
  await fireEvent.press(await ui.findByText('Xem chi tiết kiện 1'));

  expect(await ui.findByText(/Máy chủ đã ghi nhận giao kiện lúc/)).toBeOnTheScreen();
  expect(ui.queryByText('Phân công chưa xác nhận việc nhận hàng.')).toBeNull();
});
