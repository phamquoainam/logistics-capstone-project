import React, { useLayoutEffect, useRef, useState } from 'react';
import { AppState, Keyboard, Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { parseCourierCodDetail, prepareCourierCodSubmission } from './courierCodCollection';
import { validCompletionReference, type CourierCompletionReference } from './courierDeliveryCompletion';
import { deliveryUuid } from './courierDeliveryAssignments';

type Detail = Parameters<typeof parseCourierCodDetail>;
type Current = Readonly<{
  state: 'CURRENT';
  selected: CourierCompletionReference;
  actor: string;
  station: string;
  body: unknown;
  headers: Detail[1];
  release: Detail[2];
  details: Detail[6];
  commandKey: string;
  onReview(submission: ReturnType<typeof prepareCourierCodSubmission>): void;
}>;

/** One immutable authorized read. The owner must resolve any prior command before supplying CURRENT. */
export type CodReviewSource = Current | { state: 'LOADING' | 'DENIED' | 'UNVERIFIED' };

function read(source: Current) {
  const { selected, actor, station, body, headers, release, details } = source;
  try {
    if (!validCompletionReference(selected)) return null;
    const result = parseCourierCodDetail(body, headers, release, actor, station, selected.shipmentId, details);
    const { terms, delivery } = result.pending;
    if (delivery.assignment.id !== selected.assignmentId || delivery.assignment.version !== selected.assignmentVersion
      || !terms.bookedParcelIds.includes(selected.parcelId)) return null;
    if (result.state === 'POD_BOUND' && !deliveryUuid(source.commandKey)) return null;
    return result;
  } catch { return null; }
}

const unavailable = 'Chưa xác minh được thông tin thu hộ. Quay lại để kiểm tra trước khi tiếp tục.';

export function CourierCodReview({ source, onClose }: { source?: CodReviewSource; onClose(): void }) {
  return <View style={styles.section}>
    <Pressable accessibilityRole="button" style={styles.control} onPress={onClose}>
      <Text style={styles.label}>Quay lại danh sách kiện</Text>
    </Pressable>
    <Text accessibilityRole="header" style={styles.heading}>Thu hộ theo đơn</Text>
    {source?.state === 'CURRENT' ? <Review source={source} parsedRead={read(source)} />
      : <Text accessibilityLiveRegion="polite" style={styles.label}>
        {source?.state === 'LOADING' ? 'Đang kiểm tra thông tin thu hộ…'
          : source?.state === 'DENIED' ? 'Bạn không còn quyền xem thông tin thu hộ.'
            : 'Chưa rõ kết quả thu hộ. Kiểm tra biên nhận gốc trước khi tiếp tục.'}
      </Text>}
  </View>;
}

function snapshot(source: Current, parsed: ReturnType<typeof read>) {
  return { source, parsed, commandKey: source.commandKey, parcel: source.selected?.parcelId,
    entered: '', amountRevision: 0, delivered: false, received: false };
}

function matches(draft: ReturnType<typeof snapshot>, current: ReturnType<typeof read>) {
  const { source } = draft;
  return source.commandKey === draft.commandKey && source.selected?.parcelId === draft.parcel
    && !!current && (current === draft.parsed || JSON.stringify(current) === JSON.stringify(draft.parsed));
}

function Review({ source, parsedRead }: { source: Current; parsedRead: ReturnType<typeof read> }) {
  const [draft, setDraft] = useState(() => snapshot(source, parsedRead));
  const [notice, setNotice] = useState('');
  const active = useRef(false);
  const latest = useRef(draft);
  useLayoutEffect(() => { latest.current = draft; }, [draft]);
  useLayoutEffect(() => {
    active.current = AppState.currentState === 'active';
    function invalidate() {
      active.current = false;
      setNotice(unavailable);
    }
    if (!active.current) invalidate();
    const subscription = AppState.addEventListener('change', state => { if (state !== 'active') invalidate(); });
    const blur = AppState.addEventListener('blur', invalidate);
    return () => { active.current = false; subscription.remove(); blur.remove(); };
  }, []);

  if (draft.source !== source || (draft.parsed && !matches(draft, parsedRead))) {
    setDraft(snapshot(source, parsedRead));
    return null;
  }
  if (notice || !draft.parsed) return <Text accessibilityLiveRegion="polite" style={styles.label}>{notice || unavailable}</Text>;
  const { parsed, entered, received, delivered } = draft;
  const { terms } = parsed.pending;
  const expected = String(terms.expected.minorUnits);
  const exact = entered === expected;
  const enabled = exact && delivered && received;
  // Android can deliver an edit and a review press before React renders the edit.
  function edit(change: { entered: string } | 'delivered' | 'received') {
    const current = latest.current;
    if (!active.current || current.source !== draft.source) return;
    if (typeof change === 'string' && (!exact || current.amountRevision !== draft.amountRevision)) return;
    const next = typeof change === 'string'
      ? { ...current, [change]: !current[change] }
      : { ...current, entered: change.entered, amountRevision: current.amountRevision + 1, delivered: false, received: false };
    latest.current = next;
    setDraft(next);
  }
  function review() {
    if (!active.current || latest.current !== draft || !enabled || parsed.state !== 'POD_BOUND') return;
    active.current = false;
    try {
      // Recheck mutable transport inputs against the frozen evidence shown to the Courier.
      if (!matches(draft, read(source))) throw new Error('STALE_REVIEW');
      const submission = prepareCourierCodSubmission(parsed.pending, source.release, source.details,
        source.actor, source.selected.shipmentId, draft.commandKey, { enteredVnd: entered, delivered, cashConfirmed: received });
      setNotice('Đã chuyển sang bước kiểm tra. Chưa có biên nhận thu hộ.');
      source.onReview(submission);
    } catch { setNotice(unavailable); }
  }

  return <View style={styles.section}>
    <View style={styles.due}>
      <Text style={styles.label}>Số tiền phải thu · {terms.bookedParcelIds.length} kiện</Text>
      <Text style={styles.amount}>{expected.replace(/\B(?=(\d{3})+(?!\d))/g, '.')} VND</Text>
      <Text style={styles.label}>Tiền mặt mô phỏng</Text>
    </View>
    {parsed.state === 'AWAITING_POD'
      ? <Text style={styles.label}>Chờ máy chủ xác nhận ảnh giao hàng của tất cả kiện trong đơn.</Text>
      : <>
        <Text style={styles.label}>Số tiền đã nhận (VND)</Text>
        <TextInput accessibilityLabel="Số tiền đã nhận (VND)" value={entered} style={styles.input}
          keyboardType="number-pad" returnKeyType="done" submitBehavior="blurAndSubmit"
          autoComplete="off" autoCorrect={false} placeholder="Chỉ nhập chữ số"
          onChangeText={value => edit({ entered: value })} />
        {!!entered && !exact && <Text accessibilityLiveRegion="polite" style={styles.label}>
          Số tiền chưa khớp. Kiểm tra lại số tiền đã nhận và chỉ nhập chữ số.
        </Text>}
        {(['delivered', 'received'] as const).map(field => {
          const label = field === 'delivered' ? 'Tôi đã giao đủ kiện trong đơn' : 'Tôi đã nhận đủ tiền mặt mô phỏng';
          return <Pressable key={field + draft.amountRevision} accessibilityRole="checkbox" accessibilityLabel={label}
            accessibilityState={{ checked: draft[field], disabled: !exact }} disabled={!exact}
            style={styles.control} onPress={() => { Keyboard.dismiss(); edit(field); }}>
            <Text style={styles.label}>{draft[field] ? '☑' : '☐'} {label}</Text>
          </Pressable>;
        })}
        <Pressable accessibilityRole="button" accessibilityState={{ disabled: !enabled }} disabled={!enabled}
          style={[styles.control, styles.action, !enabled && styles.disabled]} onPress={review}>
          <Text style={styles.actionText}>Kiểm tra giao hàng và thu hộ</Text>
        </Pressable>
      </>}
  </View>;
}

const { colors, minimumTouchSize } = courierTheme;
const styles = StyleSheet.create({
  section: { gap: 8 },
  due: { backgroundColor: colors.canvas, padding: 12, borderLeftWidth: 4, borderLeftColor: colors.accent, gap: 4 },
  heading: { fontFamily: 'BeVietnamPro', fontSize: 20, fontWeight: '700', color: colors.ink },
  amount: { fontFamily: 'BeVietnamPro', fontSize: 26, fontWeight: '700', color: colors.ink, fontVariant: ['tabular-nums'] },
  label: { fontFamily: 'BeVietnamPro', fontSize: 16, color: colors.ink },
  input: { minHeight: minimumTouchSize, borderRadius: 8, borderWidth: 1, borderColor: colors.fieldBorder,
    padding: 10, color: colors.ink, fontFamily: 'BeVietnamPro', fontSize: 16 },
  control: { minHeight: minimumTouchSize, justifyContent: 'center', paddingVertical: 8 },
  action: { borderRadius: 8, paddingHorizontal: 12, backgroundColor: colors.accent },
  actionText: { fontWeight: '700', fontFamily: 'BeVietnamPro', fontSize: 16, textAlign: 'center', color: colors.ink },
  disabled: { backgroundColor: colors.border },
});
