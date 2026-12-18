import React, { useEffect, useRef, useState } from 'react';
import { AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import { randomUUID } from 'expo-crypto';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import type { CourierDeliveryAssignmentService } from '../delivery/courierDeliveryAssignmentService';
import type { HandbackConfirmation, HandbackPage, HandbackSelection } from './courierHandbacks';

type Inbox = { station: CourierSite; page: HandbackPage; unresolved: HandbackSelection[]; ticket: symbol };
type State =
  | { kind: 'stations' }
  | { kind: 'loading' | 'sending' | 'checking' }
  | { kind: 'failed'; station: CourierSite; message: string }
  | { kind: 'list'; inbox: Inbox }
  | { kind: 'review'; inbox: Inbox; selection: HandbackSelection; ticket: symbol }
  | { kind: 'unknown'; station: CourierSite; selection: HandbackSelection; ticket: symbol; listUnavailable?: boolean }
  | { kind: 'confirmed'; station: CourierSite; result: HandbackConfirmation };

function Action({ label, press, primary }: { label: string; press: () => void; primary?: boolean }) {
  return <Pressable accessibilityRole="button" onPress={press}
    style={({ pressed }) => [styles.button, primary && styles.primary, pressed && styles.pressed]}>
    <Text style={[styles.action, primary && styles.inverse]}>{label}</Text>
  </Pressable>;
}

export function CourierHandbackPanel({ service, sites }: { service: CourierDeliveryAssignmentService; sites: CourierSite[] }) {
  const [state, set] = useState<State>({ kind: 'stations' });
  const turn = useRef<symbol | null>(null);
  const stations = sites.filter(site => site.type === 'STATION');

  function reset() { turn.current = null; set({ kind: 'stations' }); }
  useEffect(() => {
    const stop = service.onDeliveryScopeChange(reset);
    const blur = AppState.addEventListener('blur', reset);
    const status = AppState.addEventListener('change', value => { if (value !== 'active') reset(); });
    return () => { turn.current = null; stop(); blur.remove(); status.remove(); };
  }, [service]);

  function failed(station: CourierSite, error: unknown) {
    const denied = error instanceof CourierApiError && (error.status === 401 || error.status === 403);
    set({ kind: 'failed', station, message: denied ? 'Bạn không còn quyền bàn giao tại trạm này.'
      : 'Chưa tải được danh sách. Hãy kiểm tra kết nối rồi tải lại trạm.' });
  }

  async function load(station: CourierSite, after: string | null = null) {
    const id = Symbol();
    turn.current = id;
    set({ kind: 'loading' });
    try {
      const page = await service.pendingHandbacks(station.id, after);
      if (turn.current !== id) return;
      const unresolved = service.unresolvedHandbacks(station.id);
      set({ kind: 'list', inbox: { station, page, unresolved, ticket: id } });
    } catch (error) {
      if (turn.current !== id) return;
      // A temporary inbox outage does not settle a prior confirmation. Never guess between requests.
      if (error instanceof CourierApiError && error.status === 503) {
        try {
          const pending = service.unresolvedHandbacks(station.id);
          const selection = state.kind === 'unknown' ? pending.find(row => row === state.selection)
            : pending.length === 1 ? pending[0] : undefined;
          if (selection) {
            set({ kind: 'unknown', station, selection, ticket: id, listUnavailable: true });
            return;
          }
        } catch (scopeError) { failed(station, scopeError); return; }
      }
      failed(station, error);
    }
  }

  function review(inbox: Inbox, selection: HandbackSelection) {
    if (turn.current !== inbox.ticket) return;
    const ticket = Symbol();
    turn.current = ticket;
    set({ kind: 'review', inbox, selection, ticket });
  }

  async function confirm(station: CourierSite, selection: HandbackSelection, receipt: boolean, ticket: symbol) {
    if (ticket !== turn.current) return;
    const id = Symbol();
    turn.current = id;
    const active = () => turn.current === id;
    set({ kind: receipt ? 'checking' : 'sending' });
    try {
      const result = await service.confirmHandback(selection,
        receipt ? 'receipt' : { confirmed: true, key: randomUUID().toLowerCase() }, active);
      if (active()) set({ kind: 'confirmed', station, result });
    } catch (error) {
      if (!active()) return;
      if (error instanceof CourierApiError && (error.status === 401 || error.status === 403)) failed(station, error);
      else if (service.unresolvedHandbacks(station.id).includes(selection)) set({ kind: 'unknown', station, selection, ticket: id });
      else failed(station, error);
    }
  }

  const inbox = state.kind === 'list' ? state.inbox : null;
  const rows = inbox?.page.items.filter(row => !inbox.unresolved.some(item => item.requestId === row.requestId)) ?? [];

  return <View style={styles.section}>
    <Text accessibilityRole="header" style={styles.title}>Bàn giao về trạm</Text>
    {state.kind === 'stations' && <>
      <Text style={styles.text}>{stations.length ? 'Chọn trạm gốc của kiện chưa giao.' : 'Chưa có trạm trong phiên này.'}</Text>
      {stations.map(site => <Action key={site.id} label={site.name + ' · ' + site.code} press={() => void load(site)} />)}
    </>}
    {inbox && <>
      <Text style={styles.heading}>{inbox.station.name}</Text>
      {inbox.unresolved.length > 0 && <Text style={styles.text}>Chưa rõ kết quả. Chỉ tra biên nhận, không xác nhận lại.</Text>}
      {inbox.unresolved.map(row => <Action key={row.requestId} label={'Tra biên nhận · ' + row.requestId}
        press={() => void confirm(inbox.station, row, true, inbox.ticket)} />)}
      <Text accessibilityLiveRegion="polite" style={styles.text}>{rows.length
        ? 'Chọn yêu cầu để đối chiếu từng kiện.' : 'Không có yêu cầu mới trên trang này.'}</Text>
      {rows.map(row => <Action key={row.requestId} label={row.parcels.length + ' kiện · ' + row.requestId}
        press={() => review(inbox, row)} />)}
      {inbox.page.nextAfter && <Action label="Trang tiếp theo" press={() => void load(inbox.station, inbox.page.nextAfter)} />}
      <Action label="Tải lại từ đầu" press={() => void load(inbox.station)} />
      <Action label="Chọn trạm khác" press={reset} />
    </>}
    {state.kind === 'review' && <>
      <Text style={styles.heading}>{state.inbox.station.name} · {state.selection.parcels.length} kiện</Text>
      <Text style={styles.text}>Yêu cầu {state.selection.requestId}</Text>
      {state.selection.parcels.map((parcel, index) => <View key={parcel.parcelId} style={styles.parcel}>
        <Text style={styles.heading}>Kiện {index + 1}</Text>
        <Text selectable style={styles.text}>{parcel.parcelId}</Text>
        <Text style={styles.text}>Phân công {parcel.assignmentId} · Bản {parcel.assignmentVersion}</Text>
      </View>)}
      <Text style={styles.text}>Chỉ xác nhận khi đã bàn giao đủ các kiện trên. Bạn vẫn là người giữ kiện cho đến khi trạm ghi nhận.</Text>
      <Action primary label={`Xác nhận đã bàn giao ${state.selection.parcels.length} kiện`}
        press={() => void confirm(state.inbox.station, state.selection, false, state.ticket)} />
      <Action label="Quay lại danh sách" press={() => {
        if (turn.current !== state.ticket) return;
        const ticket = Symbol();
        turn.current = ticket;
        set({ kind: 'list', inbox: { ...state.inbox, ticket } });
      }} />
    </>}
    {state.kind === 'failed' && <>
      <Text accessibilityRole="alert" style={styles.text}>{state.message}</Text>
      <Action label="Tải lại danh sách" press={() => void load(state.station)} />
      <Action label="Chọn trạm khác" press={reset} />
    </>}
    {state.kind === 'unknown' && <>
      <Text accessibilityRole="alert" style={styles.text}>Chưa rõ kết quả. Giữ phiên này để tra biên nhận. Không xác nhận lại.</Text>
      {state.listUnavailable && <Text style={styles.text}>Chưa tải được danh sách tại {state.station.name}. Bạn có thể tra lại xác nhận đã gửi.</Text>}
      <Action primary label="Tra biên nhận" press={() => void confirm(state.station, state.selection, true, state.ticket)} />
      <Action label="Tải lại danh sách" press={() => void load(state.station)} />
      {state.listUnavailable && <Action label="Chọn trạm khác" press={reset} />}
    </>}
    {state.kind === 'confirmed' && <>
      <Text accessibilityLiveRegion="polite" style={styles.heading}>Đã ghi nhận xác nhận của bạn</Text>
      <Text style={styles.text}>{state.station.name} · {new Date(state.result.confirmedAt).toLocaleString('vi-VN',
        { timeZone: 'Asia/Ho_Chi_Minh' })}</Text>
      <Text selectable style={styles.text}>Mã xác nhận {state.result.confirmationId}</Text>
      <Text style={styles.text}>Mã này chỉ xác nhận phần việc của bạn. Trạm ghi nhận riêng khi nhận kiện.</Text>
      <Action label="Tải lại danh sách" press={() => void load(state.station)} />
    </>}
    {(state.kind === 'loading' || state.kind === 'checking' || state.kind === 'sending') &&
      <Text accessibilityLiveRegion="polite" style={styles.text}>{state.kind === 'loading' ? 'Đang tải yêu cầu…'
        : state.kind === 'checking' ? 'Đang tra biên nhận…' : 'Đang gửi xác nhận…'}</Text>}
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  section: { backgroundColor: colors.surface, gap: 12, padding: 14, borderRadius: 10 },
  title: { color: colors.ink, fontSize: 20, fontWeight: '700' },
  heading: { color: colors.ink, fontSize: 16, fontWeight: '700' },
  text: { color: colors.ink, fontSize: 16, lineHeight: 23 },
  parcel: { gap: 4, padding: 12, backgroundColor: colors.canvas, borderLeftWidth: 4, borderLeftColor: colors.brandOrange },
  button: { minHeight: minimumTouchSize, justifyContent: 'center', padding: 12, borderRadius: 8,
    borderWidth: 1, borderColor: colors.fieldBorder },
  action: { color: colors.action, fontSize: 16, fontWeight: '600' },
  primary: { backgroundColor: colors.action, borderColor: colors.action },
  inverse: { color: colors.surface },
  pressed: { opacity: 0.72 },
});
