import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import type { PickupDetail, PickupPage, PickupSelection } from './courierPickup';
import type { CourierPickupService } from './courierPickupService';

type Props = { service: CourierPickupService; sites: CourierSite[] };
type Display = { mode: 'loading' } | { mode: 'hidden' } | { mode: 'error'; message: string }
  | { mode: 'list'; page: PickupPage; cursors: string[] }
  | { mode: 'detail'; detail: PickupDetail; cursors: string[] };

function windowText({ slot }: PickupSelection) {
  const format = new Intl.DateTimeFormat('vi-VN', { timeZone: slot.zone, hour: '2-digit', minute: '2-digit',
    day: '2-digit', month: '2-digit', year: 'numeric', hourCycle: 'h23' });
  return format.format(new Date(slot.start)) + ' – ' + format.format(new Date(slot.end));
}

function failureMessage(error: unknown) {
  if (error instanceof CourierApiError) {
    if (error.status === 401) return 'Phiên đã hết hạn. Vui lòng đăng nhập lại.';
    if (error.status === 403) return 'Bạn chưa có quyền xem nhiệm vụ lấy hàng tại trạm này.';
    if ([404, 409, 412].includes(error.status)) return 'Phân công hoặc quyền truy cập đã thay đổi. Hãy tải lại danh sách.';
  }
  return 'Chưa tải được nhiệm vụ lấy hàng. Kiểm tra kết nối rồi thử lại.';
}

function Action({ title, onPress }: { title: string; onPress: () => void }) {
  return <Pressable accessibilityRole="button" onPress={onPress} style={({ pressed }) => [styles.action, pressed && styles.pressed]}>
    <Text style={styles.link}>{title}</Text>
  </Pressable>;
}

export function CourierPickupPanel({ service, sites }: Props) {
  const [view, setView] = useState<Display>(() => AppState.currentState === 'background' || AppState.currentState === 'inactive'
    ? { mode: 'hidden' } : { mode: 'loading' });
  const generation = useRef(0);
  const station = (id: string) => sites.find(site => site.id === id && site.type === 'STATION')?.name;

  const read = useCallback((cursors: string[], selected?: PickupSelection) => {
    const turn = ++generation.current;
    const result = selected
      ? service.detail(selected).then<Display>(detail => ({ mode: 'detail', detail, cursors }))
      : service.list(cursors.at(-1), 10).then<Display>(page => ({ mode: 'list', page, cursors }));
    return result.then(
      next => { if (turn === generation.current) setView(next); },
      error => { if (turn === generation.current) setView({ mode: 'error', message: failureMessage(error) }); },
    );
  }, [service]);

  function load(cursors: string[], selected?: PickupSelection) {
    setView({ mode: 'loading' });
    return read(cursors, selected);
  }

  useEffect(() => {
    const invalidate = () => {
      generation.current++;
      service.dismiss();
    };
    const hide = () => { invalidate(); setView({ mode: 'hidden' }); };
    const state = AppState.addEventListener('change', next => { if (next !== 'active') hide(); });
    const blur = AppState.addEventListener('blur', hide);
    if (AppState.currentState !== 'background' && AppState.currentState !== 'inactive') void read([]);
    return () => { invalidate(); state.remove(); blur.remove(); };
  }, [service, read]);

  if (view.mode === 'loading') return <View style={styles.loading}>
    <ActivityIndicator color={courierTheme.colors.action} />
    <Text style={styles.text} accessibilityLiveRegion="polite">Đang kiểm tra phân công…</Text>
  </View>;
  if (view.mode === 'hidden' || view.mode === 'error') return <View style={styles.panel}>
    {view.mode === 'error' && <Text accessibilityRole="alert" style={styles.error}>{view.message}</Text>}
    <Action title="Tải lại danh sách lấy hàng" onPress={() => void load([])} />
  </View>;

  if (view.mode === 'detail') {
    const task = view.detail;
    const address = task.pickupAddress;
    const scanned = task.parcels.filter(item => item.scanId !== null).length;
    return <View style={styles.panel}>
      <Action title="Quay lại danh sách lấy hàng" onPress={() => void load(view.cursors)} />
      <Text accessibilityRole="header" style={styles.title}>{station(task.stationId)}</Text>
      <Text style={styles.text}>{windowText(task)}</Text>
      <Text style={styles.label}>Địa chỉ lấy hàng</Text>
      <Text style={styles.text}>{[address.addressLine, address.locality, address.administrativeArea].join(', ')}</Text>
      <Text accessibilityRole="header" style={styles.title}>Đã quét {scanned}/{task.parcelCount} kiện</Text>
      {task.parcels.map((item, index) => <View style={styles.row} key={item.parcelId}>
        <Text style={styles.label}>Kiện {index + 1} · {item.scanId ? 'Đã quét' : 'Chưa quét'}</Text>
        <Text style={styles.code}>{item.parcelId}</Text>
      </View>)}
    </View>;
  }

  const { items, nextAfter } = view.page;
  const cursors = view.cursors;
  return <View style={styles.panel}>
    <Text accessibilityRole="header" style={styles.title}>Lịch lấy hàng</Text>
    {!items.length && <Text style={styles.text} accessibilityLiveRegion="polite">{cursors.length
      ? 'Không còn nhiệm vụ ở trang này.' : 'Bạn chưa có nhiệm vụ lấy hàng đang mở.'}</Text>}
    {items.map(item => <Pressable key={item.assignmentId} accessibilityRole="button" accessibilityHint="Xem địa chỉ và từng kiện"
      style={({ pressed }) => [styles.row, pressed && styles.pressed]} onPress={() => void load(cursors, item)}>
      <Text style={styles.label}>{station(item.stationId)} · {item.parcelCount} kiện</Text>
      <Text style={styles.text}>{windowText(item)}</Text>
      <Text style={styles.code}>Mã phân công {item.assignmentId}</Text>
      <Text style={styles.link}>Xem nhiệm vụ</Text>
    </Pressable>)}
    {(cursors.length > 0 || nextAfter) && <View style={styles.paging}>
      {cursors.length > 0 && <Action title="Trang trước" onPress={() => void load(cursors.slice(0, -1))} />}
      <Text style={styles.text}>Trang {cursors.length + 1}</Text>
      {nextAfter && <Action title="Trang sau" onPress={() => void load([...cursors, nextAfter])} />}
    </View>}
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  panel: { padding: 16, gap: 10, backgroundColor: colors.surface, borderRadius: 12 },
  loading: { paddingVertical: 20, gap: 10, alignItems: 'center' },
  row: { borderTopWidth: 1, borderColor: colors.border, paddingVertical: 12, gap: 6 },
  title: { fontSize: 19, fontWeight: '700', color: colors.ink },
  label: { fontSize: 16, fontWeight: '600', color: colors.ink },
  text: { fontSize: 16, lineHeight: 23, color: colors.ink },
  code: { fontSize: 14, lineHeight: 20, color: '#485a72', flexShrink: 1 },
  action: { justifyContent: 'center', minHeight: minimumTouchSize, paddingHorizontal: 4 },
  link: { color: colors.action, fontSize: 16, fontWeight: '700', textDecorationLine: 'underline' },
  pressed: { backgroundColor: colors.canvas },
  paging: { flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 8 },
  error: { color: '#a32922', fontSize: 16, lineHeight: 22 },
});
