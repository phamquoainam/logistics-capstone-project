import React, { useCallback, useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { randomUUID } from 'expo-crypto';
import { useCourierFocus } from '../../platform/useCourierFocus';
import type { CorrectionOffer, Holder } from './courierRemittanceSubmission';
import { reviewCourierRemittance } from './courierRemittanceReview';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import { canReadRemittance, canSelectCollections, type CourierDeliveryAssignmentService } from './courierDeliveryAssignmentService';
import { cashTime as time, type RemittanceShift } from './courierRemittanceSelection';

type Props = { courierId: string; sites: CourierSite[]; service: CourierDeliveryAssignmentService };
type ReadPage = ReturnType<Props['service']['remittancePages']>;
type List = { station: CourierSite; shift: RemittanceShift | null; shifts: readonly RemittanceShift[];
  ids: readonly string[]; next: string | null; read: ReadPage };
type Quote = Awaited<ReturnType<Props['service']['reviewRemittance']>>;
type Receipt = Awaited<ReturnType<Props['service']['remittanceReceipt']>>;
const money = (vnd: number) => vnd.toLocaleString('vi-VN') + '\u00a0₫';
const declaredAmount = (value?: string) => value && !/\D/.test(value) ? Number(value) : NaN;
const holders = { COURIER: 'Tôi đang giữ', CASHIER: 'Thu ngân đang giữ', UNKNOWN: 'Chưa xác định' };
type State = { kind: 'stations'; epoch: number } | { kind: 'loading' | 'checking' } | { kind: 'error'; message: string }
  | { kind: 'review'; station: CourierSite; quote: Quote; amounts: Record<string, string>; confirming: boolean }
  | { kind: 'receipt'; station: CourierSite; key: string; receipt: Receipt;
      choice?: { collectionId: string; holder: Holder }; notice?: string; offer?: CorrectionOffer }
  | { kind: 'list'; list: List; selected: string[]; selectedOnly: boolean };

function shiftHours(shift: RemittanceShift) {
  return 'Từ ' + time(shift.startsAt) + '\nĐến ' + time(shift.endsAt);
}

function Choice({ label, press, checked, collectionId, shiftId }: {
  label: string; press: () => void; checked?: boolean; collectionId?: string; shiftId?: string;
}) {
  return <Pressable accessibilityRole={checked === undefined ? 'button' : 'checkbox'}
    accessibilityLabel={collectionId ? label + ' · Khoản ' + collectionId : shiftId ? label + ' · Mã ca ' + shiftId : label}
    accessibilityState={checked === undefined ? {} : { checked }}
    onPress={press} style={({ pressed }) => [styles.choice, checked && styles.selected, pressed && styles.pressed]}>
    <Text style={styles.label}>{checked === undefined ? '' : checked ? '☑  ' : '☐  '}{label}</Text>
    {shiftId && <Text style={styles.identifier}>{shiftId}</Text>}
  </Pressable>;
}

function useRemittanceView() {
  const [state, set] = useState<State>({ kind: 'stations', epoch: 0 });
  const visible = useRef<State | null>(null);
  useLayoutEffect(() => {
    visible.current = state;
    return () => { visible.current = null; };
  }, [state]);
  const retire = useCallback(() => { visible.current = null; }, []);
  const isCurrent = () => visible.current === state;
  function revise(next: Extract<State, { kind: 'review' | 'receipt' }>) {
    if (!isCurrent()) return;
    // Retire the old confirmation before React commits the edited amount or holder.
    retire();
    set(current => current === state ? next : current);
  }
  return { state, set, retire, isCurrent, revise };
}

export function CourierRemittanceSelectionPanel({ courierId, sites, service }: Props) {
  const { state, set, retire, isCurrent, revise } = useRemittanceView();
  const hasSelection = sites.some(canSelectCollections);
  const turn = useRef<symbol | null>(null);
  const busy = useRef(false);
  const reset = useCallback(() => {
    retire();
    turn.current = null;
    // Remount the picker so a queued press cannot follow the new handler after focus returns.
    if (busy.current) set({ kind: 'checking' });
    else set(current => ({ kind: 'stations', epoch: current.kind === 'stations' ? current.epoch + 1 : 0 }));
  }, [retire, set]);
  const focused = useCourierFocus(reset);
  const [loaded, setLoaded] = useState<{ page: State; result: 'ready' | 'failed' }>();
  const storage = loaded?.page === state ? loaded.result : 'checking';
  useEffect(() => {
    if (state.kind !== 'stations' || !service.durableReceipts || !service.canSubmitRemittance) return;
    let live = true;
    Promise.all(sites.filter(canReadRemittance).map(site => service.restoreRemittances(courierId, site.id)))
      .then(() => { if (live) setLoaded({ page: state, result: 'ready' }); },
        () => { if (live) setLoaded({ page: state, result: 'failed' }); });
    return () => { live = false; };
  }, [courierId, service, sites, state]);

  useEffect(() => {
    const unsubscribe = service.onRemittanceContextChange(reset);
    return () => { turn.current = null; unsubscribe(); };
  }, [service, reset]);

  async function load(station: CourierSite, shift: RemittanceShift | null, prior?: List) {
    if (!focused() || busy.current || !isCurrent()) return;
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
  const station = state.kind === 'review' ? state.station : list?.station;
  const shift = state.kind === 'review' ? state.quote : list?.shift;
  const selected = new Set(state.kind === 'list' ? state.selected : []);
  async function run(operation: (active: () => boolean) => Promise<State>) {
    if (!focused() || !isCurrent() || busy.current) return;
    const id = turn.current ?? Symbol();
    turn.current = id;
    const active = () => focused() && turn.current === id;
    busy.current = true;
    set({ kind: 'checking' });
    try {
      const result = await operation(active);
      if (active()) set(result);
    } catch (error) {
      if (active()) set({ kind: 'error', message: error instanceof CourierApiError && error.status === 403
        ? 'Bạn không còn quyền thực hiện thao tác này.'
        : 'Chưa xác minh được kết quả. Trở về danh sách trạm và tra biên nhận nếu đã gửi. Không gửi lại.' });
    } finally {
      busy.current = false;
      if (!active()) set({ kind: 'stations', epoch: 0 });
    }
  }
  const entries = state.kind === 'review' ? state.quote.items.map(({ collectionId }) =>
    ({ collectionId, declaredVnd: declaredAmount(state.amounts[collectionId]) })) : [];
  const valid = entries.length > 0 && entries.every(row => Number.isSafeInteger(row.declaredVnd))
    && Number.isSafeInteger(entries.reduce((sum, row) => sum + row.declaredVnd, 0));
  const review = state.kind === 'review' && valid ? reviewCourierRemittance(state.quote, state.quote, entries) : null;
  return <View style={styles.section}>
    <Text accessibilityRole="header" style={styles.heading}>{hasSelection ? 'Chọn khoản thu hộ' : 'Biên nhận nộp quỹ'}</Text>
    {state.kind === 'stations' && service.durableReceipts && service.canSubmitRemittance && storage !== 'ready' ?
      storage === 'failed' ? <>
        <Text accessibilityRole="alert" style={styles.text}>Chưa đọc được lệnh đã lưu. Không nộp lại khi chưa kiểm tra.</Text>
        <Choice label="Kiểm tra lại" press={reset} /></>
        : <Text accessibilityLiveRegion="polite" style={styles.text}>Đang kiểm tra lệnh đã lưu…</Text>
      : state.kind === 'stations' && <>
      {hasSelection && <Text style={styles.text}>Chọn trạm nộp quỹ để kiểm tra ca đang mở.</Text>}
      {service.canSubmitRemittance && <Text style={styles.text}>
        Nếu không tra được biên nhận sau khi gửi, hãy nhờ thu ngân tại trạm đối chiếu sổ ca. Không nộp lại khi chưa rõ kết quả.
      </Text>}
      {sites.filter(canReadRemittance).map(station => <View key={state.epoch + ':' + station.id} style={styles.group}>
        {canSelectCollections(station)
          ? <Choice label={station.name + ' · ' + station.code} press={() => void load(station, null)} />
          : <>
            <Text style={styles.label}>{station.name} · {station.code}</Text>
            <Text style={styles.text}>{service.remittanceKeys(courierId, station.id).length
              ? 'Bạn chỉ có quyền xem biên nhận.' : 'Không có biên nhận đã lưu trên thiết bị này.'}</Text>
          </>}
        {service.canSubmitRemittance && service.remittanceKeys(courierId, station.id).map((key, index) =>
          <Choice key={key} label={'Tra biên nhận lần nộp ' + (index + 1) + ' · ' + station.code}
            press={() => void run(async active => ({ kind: 'receipt', station, key,
              receipt: await service.remittanceReceipt(key, active) }))} />)}
      </View>)}
    </>}
    {state.kind === 'loading' && <Text accessibilityLiveRegion="polite" style={styles.text}>Đang kiểm tra quyền và danh sách…</Text>}
    {state.kind === 'checking' && <Text accessibilityLiveRegion="polite" style={styles.text}>Đang đối chiếu với trạm…</Text>}
    {state.kind === 'error' && <Text accessibilityRole="alert" style={styles.text}>{state.message}</Text>}
    {state.kind !== 'stations' && state.kind !== 'checking' && <Choice label="Chọn lại trạm" press={reset} />}
    {station && <Text style={styles.label}>{station.name} · {station.code}</Text>}
    {shift && <>
      <Text style={styles.text}>{shiftHours(shift)} · Giờ Việt Nam</Text>
      <Text style={styles.label}>Mã ca {shift.shiftId}</Text>
    </>}
    {list && state.kind === 'list' && <>
      {!list.shift ? <>
        <Text style={styles.text}>{list.shifts.length ? 'Chọn ca đang mở · Giờ Việt Nam' : 'Trạm chưa có ca đang mở.'}</Text>
        {list.shifts.map(row => <Choice key={row.shiftId}
          label={shiftHours(row)} shiftId={row.shiftId}
          press={() => void load(list.station, row, list)} />)}
      </> : <>
        <Choice label="Chọn lại ca" press={() => void load(list.station, null)} />
        <Text accessibilityLiveRegion="polite" style={styles.label}>{list.ids.length
          ? 'Đã chọn ' + state.selected.length + ' khoản' : 'Bạn chưa có khoản đủ điều kiện nộp trong ca này.'}</Text>
        {list.ids.length > 0 && <Text style={styles.text}>Lựa chọn tạm thời. Chưa gửi đề nghị nộp quỹ.</Text>}
        {service.canSubmitRemittance && selected.size > 0 &&
          <Choice label="Kiểm tra khoản phải nộp" press={() => void run(async active => ({
            kind: 'review', station: list.station, amounts: {}, confirming: false,
            quote: await service.reviewRemittance(courierId, list.station.id, list.shift!, state.selected, active),
          }))} />}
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
    {state.kind === 'review' && <>
      {state.quote.items.map(({ collectionId, dueVnd }, index) => <View key={collectionId} style={styles.group}>
        <Text style={styles.text}>Khoản {collectionId}</Text>
        <Text style={styles.label}>Phải nộp {money(dueVnd)}</Text>
        {state.confirming ? <Text style={styles.text}>Khai nộp {money(Number(state.amounts[collectionId]))}</Text>
          : <TextInput accessibilityLabel={'Số tiền khai nộp ' + collectionId} keyboardType="number-pad"
            returnKeyType="done" submitBehavior="blurAndSubmit" autoComplete="off" autoCorrect={false}
            placeholder="Số tiền khai nộp (VND)" style={[styles.choice, styles.text]} value={state.amounts[collectionId] ?? ''}
            onChangeText={value => {
              set(current => current.kind === 'review' && current.quote === state.quote && !current.confirming
                ? { ...current, amounts: { ...current.amounts, [collectionId]: value } } : current);
            }} />}
        {!!state.amounts[collectionId] && !Number.isSafeInteger(entries[index].declaredVnd) &&
          <Text accessibilityRole="alert" accessibilityLiveRegion="polite" style={styles.text}>
            Số tiền không hợp lệ. Chỉ nhập chữ số, không dùng dấu phân cách.
          </Text>}
        {review?.lines[index].differs && <Text style={styles.text}>
          {entries[index].declaredVnd < dueVnd ? 'Khai thiếu ' : 'Khai thừa '}{money(Math.abs(entries[index].declaredVnd - dueVnd))}
        </Text>}
      </View>)}
      {review ? <>
        <Text style={styles.label}>Tổng khai nộp {money(review.declaredVnd)} · Phải nộp {money(review.dueVnd)}</Text>
        {review.differs && <Text accessibilityRole="alert" style={styles.text}>Có khoản khai khác số phải nộp. Kiểm tra từng khoản trước khi gửi.</Text>}
        {state.confirming ? <>
          <Choice label="Sửa số tiền" press={() => revise({ ...state, confirming: false })} />
          <Choice label="Xác nhận gửi đề nghị nộp quỹ" press={() => void run(async active => {
            const key = randomUUID().toLowerCase();
            return { kind: 'receipt', station: state.station, key,
              receipt: await service.submitRemittance(state.quote, entries, key, active) };
          })} />
        </> : <Choice label="Xem lại trước khi gửi"
          press={() => revise({ ...state, confirming: true })} />}
      </> : <Text style={styles.text}>Nhập số tiền nguyên cho từng khoản.</Text>}
    </>}
    {state.kind === 'receipt' && <>
      <View>
        <Text style={styles.label}>{state.station.name}</Text>
        <Text style={styles.text}>Đã gửi {time(state.receipt.submittedAt)}</Text>
      </View>
      <Text selectable style={styles.text}>Mã lần nộp{'\n'}<Text style={styles.identifier}>{state.receipt.requestId}</Text></Text>
      {state.notice && <Text accessibilityLiveRegion="polite" style={styles.label}>{state.notice}</Text>}
      {state.receipt.lines.map(line => {
        const { collectionId, declaredVnd, count } = line;
        if (state.offer && state.offer.collectionId !== collectionId) return null;
        const correction = service.correctionAction(state.key, line);
        const shortage = state.offer?.step === 'SUBMIT_SHORTAGE';
        const saved = service.hasHolderCommand(state.key, collectionId);
        const context = state.receipt.lines.length > 1 ? collectionId : undefined;
        const choice = state.choice?.collectionId === collectionId ? state.choice : undefined;
        return <View key={collectionId} style={styles.group}>
          <Text style={styles.label}>Khai nộp {money(declaredVnd)}</Text>
          <Text selectable style={styles.text}>Mã khoản thu{'\n'}<Text style={styles.identifier}>{collectionId}</Text></Text>
          {count ? <>
            <Text style={styles.label}>{count.discrepancy ? 'Có chênh lệch' : 'Đã kiểm đếm'} · {time(count.countedAt)}</Text>
            <Text style={styles.text}>Biên nhận{'\n'}<Text style={styles.identifier}>{count.receiptId}</Text></Text>
            <Text style={styles.text}>Đếm {money(count.countedVnd)}{'\n'}Chấp nhận {money(count.acceptedVnd)}</Text>
            <Text style={styles.text}>Còn thiếu {money(count.outstandingVnd)}{'\n'}Dư {money(count.excessVnd)}</Text>
            {correction && <>
              {state.offer && <>
                <Text style={styles.label}>{shortage ? 'Nộp bù' : 'Nhận lại tiền dư'} {money(state.offer.differenceVnd)}</Text>
                <Text selectable style={styles.text}>Hồ sơ {state.offer.caseId}{'\n'}Ca {state.receipt.shiftId}</Text>
                <Text style={styles.text}>Chỉ xác nhận sau khi đã {shortage ? 'giao tiền cho' : 'nhận tiền từ'} thu ngân. Bộ phận tài chính sẽ đối chiếu riêng.</Text>
              </>}
              <Choice key={state.offer?.caseId ?? correction} collectionId={context}
                label={state.offer ? shortage ? 'Tôi đã nộp bù' : 'Tôi đã nhận lại tiền dư'
                  : correction === 'receipt' ? 'Tra biên nhận điều chỉnh' : 'Kiểm tra cách xử lý chênh lệch'}
                press={() => void run(async active => {
                  try {
                    const result = await service.remittanceCorrection(state.key, state.receipt, collectionId,
                      state.offer ? { item: state.offer, key: randomUUID().toLowerCase() } : correction, active);
                    if (!('receiptId' in result)) return { ...state, offer: result, notice: undefined };
                    return { ...state, offer: undefined, notice:
                      (result.item.step === 'SUBMIT_SHORTAGE' ? 'Đã ghi nhận nộp bù ' : 'Đã nhận lại tiền dư ')
                      + money(result.item.differenceVnd) + ' · ' + time(result.recordedAt) + '\nBiên nhận ' + result.receiptId
                      + '\nKhoản ' + collectionId + ' cần bộ phận tài chính đối chiếu.' };
                  } catch (error) {
                    if (error instanceof CourierApiError && error.status === 403) throw error;
                    return { ...state, offer: undefined, notice: service.correctionAction(state.key, line) === 'receipt'
                      ? 'Chưa xác minh được kết quả. Hãy tra biên nhận điều chỉnh. Không giao hoặc nhận tiền lần nữa.'
                      : 'Chưa xác minh được bước xử lý chênh lệch. Hãy kiểm tra lại với thu ngân.' };
                  }
                })} />
              {state.offer && <Choice label="Quay lại biên nhận" press={() => revise({ ...state, offer: undefined })} />}
            </>}
          </> : <>
            <Text style={styles.label}>Chưa có biên nhận kiểm đếm</Text>
            {canSelectCollections(state.station) && !saved && (Object.keys(holders) as Holder[]).map(holder =>
              <Choice key={holder} label={holders[holder]} collectionId={context} checked={choice?.holder === holder}
                press={() => revise({ ...state, choice: { collectionId, holder } })} />)}
          </>}
          {!state.offer && canSelectCollections(state.station) && (saved || (!count && choice)) && <Choice key={choice?.holder} collectionId={context}
            label={saved ? 'Tra biên nhận khai báo' : 'Xác nhận người giữ tiền'}
            press={() => void run(async active => {
              const result = await service.remittanceHolder(state.key, state.receipt, collectionId,
                saved ? 'receipt' : { holder: choice!.holder, key: randomUUID().toLowerCase() }, active);
              return { ...state, choice: undefined, notice: 'Khoản ' + collectionId + ' · ' + holders[result.holder]
                + ' · ' + time(result.recordedAt) + ' · Biên nhận ' + result.receiptId };
            })} />}
        </View>;
      })}
      <Choice label="Cập nhật biên nhận" press={() => void run(async active => ({
        kind: 'receipt', key: state.key, station: state.station, receipt: await service.remittanceReceipt(state.key, active),
      }))} />
    </>}
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  group: { gap: 8, paddingVertical: 8, borderTopWidth: 1, borderColor: colors.border },
  section: { backgroundColor: colors.surface, padding: 16, gap: 12, borderRadius: 16 },
  heading: { fontFamily: 'BeVietnamPro', fontSize: 20, fontWeight: '700', color: colors.ink },
  text: { fontFamily: 'BeVietnamPro', fontSize: 16, color: colors.ink },
  label: { fontFamily: 'BeVietnamPro', fontSize: 16, color: colors.action, fontWeight: '600' },
  identifier: { marginTop: 6, fontFamily: 'monospace', fontSize: 12, color: colors.muted },
  choice: { borderRadius: 8, padding: 12, borderWidth: 1, borderColor: colors.fieldBorder,
    minHeight: minimumTouchSize, justifyContent: 'center' },
  selected: { borderLeftWidth: 4, borderLeftColor: colors.accent, backgroundColor: colors.canvas },
  pressed: { opacity: 0.7 },
});
