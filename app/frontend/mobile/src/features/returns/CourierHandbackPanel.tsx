import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { randomUUID } from 'expo-crypto';
import { useCourierFocus } from '../../platform/useCourierFocus';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import type { CourierDeliveryAssignmentService } from '../delivery/courierDeliveryAssignmentService';
import type { HandbackConfirmation, HandbackPage, HandbackSelection } from './courierHandbacks';

type Inbox = { station: CourierSite; page: HandbackPage; unresolved: HandbackSelection[]; confirmed: HandbackSelection[] };
type State =
  | { kind: 'stations'; epoch: number }
  | { kind: 'loading' | 'sending' | 'checking' }
  | { kind: 'failed'; station: CourierSite; message: string }
  | { kind: 'list'; inbox: Inbox }
  | { kind: 'review'; inbox: Inbox; selection: HandbackSelection }
  | { kind: 'unknown'; station: CourierSite; selection: HandbackSelection; listUnavailable?: boolean }
  | { kind: 'confirmed'; station: CourierSite; selection: HandbackSelection; result: HandbackConfirmation; reread: boolean };

function Action({ label, press, primary }: { label: string; press: () => void; primary?: boolean }) {
  return <Pressable accessibilityRole="button" onPress={press}
    style={({ pressed }) => [styles.button, primary && styles.primary, pressed && styles.pressed]}>
    <Text style={[styles.action, primary && styles.inverse]}>{label}</Text>
  </Pressable>;
}

export function CourierHandbackPanel({ service, sites }: { service: CourierDeliveryAssignmentService; sites: CourierSite[] }) {
  const [state, renderState] = useState<State>({ kind: 'stations', epoch: 0 });
  // Retire all buttons on the same screen together, before React renders the next one.
  const current = useRef(state);
  const set = useCallback((next: State) => {
    current.current = next;
    renderState(next);
  }, []);
  // Remount Pressable on reset so a queued Android tap cannot use a replacement handler.
  const stationEpoch = useRef(0);
  const reset = useCallback(() => set({ kind: 'stations', epoch: ++stationEpoch.current }), [set]);
  const visible = useCourierFocus(reset);
  useEffect(() => service.onDeliveryScopeChange(reset), [service, reset]);
  const stations = sites.filter(site => site.type === 'STATION');
  const canAct = () => visible() && current.current === state;

  function failed(station: CourierSite, error: unknown) {
    const denied = error instanceof CourierApiError && (error.status === 401 || error.status === 403);
    set({ kind: 'failed', station, message: denied ? 'Bạn không còn quyền bàn giao tại trạm này.'
      : 'Chưa tải được danh sách. Hãy kiểm tra kết nối rồi tải lại trạm.' });
  }

  async function load(station: CourierSite, after: string | null = null) {
    if (!canAct()) return;
    const loading = { kind: 'loading' } as const;
    set(loading);
    try {
      const page = await service.pendingHandbacks(station.id, after);
      if (!visible() || current.current !== loading) return;
      const unresolved = service.unresolvedHandbacks(station.id);
      const confirmed = service.confirmedHandbacks(station.id);
      set({ kind: 'list', inbox: { station, page, unresolved, confirmed } });
    } catch (error) {
      if (!visible() || current.current !== loading) return;
      // A temporary inbox outage does not settle a prior confirmation. Never guess between requests.
      if (error instanceof CourierApiError && error.status === 503) {
        try {
          const pending = service.unresolvedHandbacks(station.id);
          const selection = state.kind === 'unknown' ? pending.find(row => row === state.selection)
            : pending.length === 1 ? pending[0] : undefined;
          if (selection) {
            set({ kind: 'unknown', station, selection, listUnavailable: true });
            return;
          }
        } catch (scopeError) { failed(station, scopeError); return; }
      }
      failed(station, error);
    }
  }

  function review(inbox: Inbox, selection: HandbackSelection) {
    if (canAct()) set({ kind: 'review', inbox, selection });
  }

  async function confirm(station: CourierSite, selection: HandbackSelection, receipt: boolean) {
    if (!canAct()) return;
    const progress = { kind: receipt ? 'checking' : 'sending' } as const;
    set(progress);
    const active = () => visible() && current.current === progress;
    try {
      const result = await service.confirmHandback(selection,
        receipt ? 'receipt' : { confirmed: true, key: randomUUID().toLowerCase() }, active);
      if (active()) set({ kind: 'confirmed', station, selection, result, reread: receipt });
    } catch (error) {
      if (!active()) return;
      if (error instanceof CourierApiError && (error.status === 401 || error.status === 403)) failed(station, error);
      else if (service.unresolvedHandbacks(station.id).includes(selection)) set({ kind: 'unknown', station, selection });
      else if (receipt && service.confirmedHandbacks(station.id).includes(selection))
        set({ kind: 'failed', station, message: 'Chưa đối chiếu được xác nhận gốc. Tải lại danh sách để tra biên nhận. Không xác nhận lại.' });
      else failed(station, error);
    }
  }

  const inbox = state.kind === 'list' ? state.inbox : null;
  const sent = new Set(inbox && [...inbox.unresolved, ...inbox.confirmed].map(item => item.requestId));
  const rows = inbox?.page.items.filter(row => !sent.has(row.requestId)) ?? [];

  return <View style={styles.section}>
    <Text accessibilityRole="header" style={styles.title}>Bàn giao về trạm</Text>
    {state.kind === 'stations' && <>
      <Text style={styles.text}>{stations.length ? 'Chọn trạm gốc của kiện chưa giao.' : 'Chưa có trạm trong phiên này.'}</Text>
      {stations.map(site => <Action key={state.epoch + ':' + site.id} label={site.name + ' · ' + site.code} press={() => void load(site)} />)}
    </>}
    {inbox && <>
      <Text style={styles.heading}>{inbox.station.name}</Text>
      {inbox.unresolved.length > 0 && <Text style={styles.text}>Chưa rõ kết quả. Chỉ tra biên nhận, không xác nhận lại.</Text>}
      {inbox.unresolved.map(row => <Action key={row.requestId} label={'Tra biên nhận · ' + row.requestId}
        press={() => void confirm(inbox.station, row, true)} />)}
      <Text accessibilityLiveRegion="polite" style={styles.text}>{rows.length
        ? 'Chọn yêu cầu để đối chiếu từng kiện.' : 'Không có yêu cầu mới trên trang này.'}</Text>
      {rows.map(row => <Action key={row.requestId} label={row.parcels.length + ' kiện · ' + row.requestId}
        press={() => review(inbox, row)} />)}
      {inbox.page.nextAfter && <Action label="Trang tiếp theo" press={() => void load(inbox.station, inbox.page.nextAfter)} />}
      {inbox.confirmed.length > 0 && <Text style={styles.heading}>Đã xác nhận trong phiên này</Text>}
      {inbox.confirmed.map(row => <Action key={row.requestId} label={'Đối chiếu lại · ' + row.requestId}
        press={() => void confirm(inbox.station, row, true)} />)}
      <Action label="Tải lại từ đầu" press={() => void load(inbox.station)} />
      <Action label="Chọn trạm khác" press={() => { if (canAct()) reset(); }} />
    </>}
    {state.kind === 'review' && <>
      <Text style={styles.heading}>{state.inbox.station.name} · {state.selection.parcels.length} kiện</Text>
      <Text selectable style={styles.text}>Yêu cầu{'\n'}<Text style={styles.identifier}>{state.selection.requestId}</Text></Text>
      {state.selection.parcels.map((parcel, index) => <View key={parcel.parcelId} style={styles.parcel}>
        <Text style={styles.heading}>Kiện {index + 1}</Text>
        <Text selectable style={styles.text}>{parcel.parcelId}</Text>
        <Text style={styles.text}>Phân công {parcel.assignmentId} · Bản {parcel.assignmentVersion}</Text>
      </View>)}
      <Text style={styles.text}>Chỉ xác nhận khi đã bàn giao đủ các kiện trên. Bạn vẫn là người giữ kiện cho đến khi trạm ghi nhận.</Text>
      <Action primary label={`Xác nhận đã bàn giao ${state.selection.parcels.length} kiện`}
        press={() => void confirm(state.inbox.station, state.selection, false)} />
      <Action label="Quay lại danh sách" press={() => {
        if (canAct()) set({ kind: 'list', inbox: state.inbox });
      }} />
    </>}
    {state.kind === 'failed' && <>
      <Text accessibilityRole="alert" style={styles.text}>{state.message}</Text>
      <Action label="Tải lại danh sách" press={() => void load(state.station)} />
      <Action label="Chọn trạm khác" press={() => { if (canAct()) reset(); }} />
    </>}
    {state.kind === 'unknown' && <>
      <Text accessibilityRole="alert" style={styles.text}>Chưa rõ kết quả. Giữ phiên này để tra biên nhận. Không xác nhận lại.</Text>
      {state.listUnavailable && <Text style={styles.text}>Chưa tải được danh sách tại {state.station.name}. Bạn có thể tra lại xác nhận đã gửi.</Text>}
      <Action primary label="Tra biên nhận" press={() => void confirm(state.station, state.selection, true)} />
      <Action label="Tải lại danh sách" press={() => void load(state.station)} />
      {state.listUnavailable && <Action label="Chọn trạm khác" press={() => { if (canAct()) reset(); }} />}
    </>}
    {state.kind === 'confirmed' && <>
      <Text accessibilityLiveRegion="polite" style={styles.heading}>{state.reread
        ? 'Đã đối chiếu xác nhận của bạn' : 'Đã ghi nhận xác nhận của bạn'}</Text>
      <Text style={styles.text}>{state.station.name} · {new Date(state.result.confirmedAt).toLocaleString('vi-VN',
        { timeZone: 'Asia/Ho_Chi_Minh' })}</Text>
      <Text selectable style={styles.text}>Yêu cầu{'\n'}<Text style={styles.identifier}>{state.selection.requestId}</Text></Text>
      <Text selectable style={styles.text}>Mã xác nhận{'\n'}<Text style={styles.identifier}>{state.result.confirmationId}</Text></Text>
      <Text style={styles.text}>Mã này chỉ xác nhận phần việc của bạn. Trạm ghi nhận riêng khi nhận kiện.</Text>
      <Action label="Đối chiếu lại xác nhận" press={() => void confirm(state.station, state.selection, true)} />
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
  title: { color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 20, fontWeight: '700' },
  heading: { color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 16, fontWeight: '700' },
  text: { color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 16, lineHeight: 23 },
  identifier: { fontFamily: 'monospace', fontSize: 12, color: colors.ink },
  parcel: { gap: 4, padding: 12, backgroundColor: colors.canvas, borderLeftWidth: 4, borderLeftColor: colors.accent },
  button: { minHeight: minimumTouchSize, justifyContent: 'center', padding: 12, borderRadius: 8,
    borderWidth: 1, borderColor: colors.fieldBorder },
  action: { color: colors.action, fontFamily: 'BeVietnamPro', fontSize: 16, fontWeight: '600' },
  primary: { backgroundColor: colors.accent, borderColor: colors.action },
  inverse: { color: colors.ink },
  pressed: { opacity: 0.72 },
});
