import React, { useEffect, useRef, useState } from 'react';
import { AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import type { CourierDeliveryAssignmentService } from './courierDeliveryAssignmentService';
import type { RemittanceShift } from './courierRemittanceSelection';

type Props = { courierId: string; sites: CourierSite[]; service: CourierDeliveryAssignmentService };
type ReadPage = ReturnType<Props['service']['remittancePages']>;
type List = { station: CourierSite; shift: RemittanceShift | null; shifts: readonly RemittanceShift[];
  ids: readonly string[]; next: string | null; read: ReadPage };
type State = { kind: 'stations' | 'loading' } | { kind: 'error'; message: string }
  | { kind: 'list'; list: List; selected: string[]; selectedOnly: boolean };

function time(value: string) {
  return new Date(value).toLocaleString('vi-VN', { day: '2-digit', month: '2-digit',
    year: 'numeric', hour: '2-digit', minute: '2-digit', timeZone: 'Asia/Ho_Chi_Minh' });
}

function Choice({ label, press, checked }: { label: string; press: () => void; checked?: boolean }) {
  return <Pressable accessibilityRole={checked === undefined ? 'button' : 'checkbox'}
    accessibilityLabel={label} accessibilityState={checked === undefined ? {} : { checked }}
    onPress={press} style={({ pressed }) => [styles.choice, checked && styles.selected, pressed && styles.pressed]}>
    <Text style={styles.label}>{checked === undefined ? '' : checked ? '☑  ' : '☐  '}{label}</Text>
  </Pressable>;
}

export function CourierRemittanceSelectionPanel({ courierId, sites, service }: Props) {
  const [state, set] = useState<State>({ kind: 'stations' });
  const turn = useRef<symbol | null>(null);
  function reset() { turn.current = null; set({ kind: 'stations' }); }

  useEffect(() => {
    const change = AppState.addEventListener('change', status => { if (status !== 'active') reset(); });
    const blur = AppState.addEventListener('blur', reset);
    const unsubscribe = service.onRemittanceContextChange(reset);
    return () => { turn.current = null; unsubscribe(); change.remove(); blur.remove(); };
  }, [service]);

  async function load(station: CourierSite, shift: RemittanceShift | null, prior?: List) {
    const id = Symbol();
    turn.current = id;
    const active = () => turn.current === id;
    set({ kind: 'loading' });
    try {
      const read = prior?.read ?? service.remittancePages(courierId, station.id);
      const more = prior && prior.shift === shift;
      const page = await read({ shift, after: more ? prior.next : null }, active);
      if (!active()) return;
      const rows = more ? [...prior.shifts, ...page.shifts] : page.shifts;
      const shifts = shift ? page.shifts : rows;
      const ids = more ? [...prior.ids, ...page.collectionIds] : page.collectionIds;
      if (new Set(ids).size !== ids.length || new Set(shifts.map(row => row.shiftId)).size !== shifts.length)
        throw new Error('REPEATED_PAGE');
      set({ kind: 'list', list: { station, shift, shifts, ids, next: page.next, read }, selectedOnly: false,
        selected: more && state.kind === 'list' ? state.selected : [] });
    } catch (error) {
      if (active()) set({ kind: 'error', message: error instanceof CourierApiError && error.status === 403
        ? 'Bạn không còn quyền chọn khoản tại trạm này.'
        : 'Không thể xác minh danh sách hiện tại. Chọn lại trạm để kiểm tra từ đầu.' });
    }
  }

  const list = state.kind === 'list' ? state.list : null;
  const selected = new Set(state.kind === 'list' ? state.selected : []);
  return <View style={styles.section}>
    <Text accessibilityRole="header" style={styles.heading}>Chọn khoản thu hộ</Text>
    {state.kind === 'stations' && <>
      <Text style={styles.text}>Chọn trạm nộp quỹ để kiểm tra ca đang mở.</Text>
      {sites.filter(site => site.type === 'STATION').map(site => <Choice key={site.id}
        label={site.name + ' · ' + site.code} press={() => void load(site, null)} />)}
    </>}
    {state.kind === 'loading' && <Text accessibilityLiveRegion="polite" style={styles.text}>Đang kiểm tra quyền và danh sách…</Text>}
    {state.kind === 'error' && <Text accessibilityRole="alert" style={styles.text}>{state.message}</Text>}
    {state.kind !== 'stations' && <Choice label="Chọn lại trạm" press={reset} />}
    {list && state.kind === 'list' && <>
      <Text style={styles.label}>{list.station.name} · {list.station.code}</Text>
      {!list.shift ? <>
        <Text style={styles.text}>{list.shifts.length ? 'Chọn ca đang mở · Giờ Việt Nam' : 'Trạm chưa có ca đang mở.'}</Text>
        {list.shifts.map(row => <Choice key={row.shiftId}
          label={time(row.startsAt) + ' – ' + time(row.endsAt) + ' · ' + row.shiftId}
          press={() => void load(list.station, row, list)} />)}
      </> : <>
        <Text style={styles.text}>Ca {time(list.shift.startsAt)} – {time(list.shift.endsAt)} · Giờ Việt Nam</Text>
        <Text style={styles.label}>Mã ca {list.shift.shiftId}</Text>
        <Choice label="Chọn lại ca" press={() => void load(list.station, null)} />
        <Text accessibilityLiveRegion="polite" style={styles.label}>{list.ids.length
          ? 'Đã chọn ' + state.selected.length + ' khoản' : 'Bạn chưa có khoản đủ điều kiện nộp trong ca này.'}</Text>
        {list.ids.length > 0 && <Text style={styles.text}>Lựa chọn tạm thời. Chưa gửi đề nghị nộp quỹ.</Text>}
        {selected.size > 0 && <Choice label={state.selectedOnly ? 'Trở lại danh sách khoản thu' : 'Xem khoản đã chọn'}
          press={() => set(current => current.kind === 'list' && current.list === list && current.selected.length
            ? { ...current, selectedOnly: !current.selectedOnly } : current)} />}
        {list.ids.filter(code => !state.selectedOnly || selected.has(code)).map(code =>
          <Choice key={code} label={'Mã khoản ' + code} checked={selected.has(code)}
            press={() => set(current => {
              if (current.kind !== 'list' || current.list !== list) return current;
              const next = current.selected.includes(code)
                ? current.selected.filter(item => item !== code) : [...current.selected, code];
              return { ...current, selected: next, selectedOnly: current.selectedOnly && next.length > 0 };
            })} />)}
      </>}
      {list.next && !state.selectedOnly && <Choice label={list.shift ? 'Xem thêm khoản' : 'Xem thêm ca'}
        press={() => void load(list.station, list.shift, list)} />}
    </>}
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  section: { backgroundColor: colors.surface, padding: 14, gap: 10, borderRadius: 10 },
  heading: { fontSize: 20, fontWeight: '700', color: colors.ink },
  text: { fontSize: 16, color: colors.ink },
  label: { fontSize: 16, color: colors.action, fontWeight: '600' },
  choice: { borderRadius: 8, padding: 12, borderWidth: 1, borderColor: colors.fieldBorder,
    minHeight: minimumTouchSize, justifyContent: 'center' },
  selected: { borderLeftWidth: 4, borderLeftColor: colors.brandOrange, backgroundColor: colors.canvas },
  pressed: { opacity: 0.7 },
});
