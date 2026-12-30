import React, { useEffect, useRef, useState } from 'react';
import { AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import type { CourierDeliveryAssignmentService, MatchedCollection } from './courierDeliveryAssignmentService';
import { cashTime } from './courierRemittanceSelection';

type Pending = Awaited<ReturnType<CourierDeliveryAssignmentService['pendingCod']>>;
type Inspection = { busy: boolean; pending?: Pending };
type Status = { kind: 'idle' } | { kind: 'ready'; pending: Pending } | { kind: 'checking' }
  | { kind: 'paused'; pending: Pending; receipts: readonly MatchedCollection[]; unresolved: number }
  | { kind: 'error'; message: string; receipts?: readonly MatchedCollection[] }
  | { kind: 'matched'; receipts: readonly MatchedCollection[] };

function statusMessage(state: Exclude<Status, { kind: 'idle' }>) {
  switch (state.kind) {
    case 'ready': return `Còn ${state.pending.count} lệnh chưa rõ kết quả. Chỉ tra biên nhận, không thu thêm tiền.`;
    case 'paused': {
      const matched = state.receipts.length ? `Đã khớp ${state.receipts.length} biên nhận. ` : '';
      return `${matched}${state.unresolved} lệnh chưa xác minh. Không thu lại tiền.`;
    }
    case 'error': return state.message;
    case 'checking': return 'Đang đối chiếu biên nhận…';
    case 'matched': return `Đã khớp ${state.receipts.length} biên nhận thu hộ. Không thu lại tiền.`;
  }
}

function explain(error: unknown) {
  if (error instanceof CourierApiError) {
    if (error.status === 401) return 'Phiên đã thay đổi. Hãy đăng nhập lại để kiểm tra biên nhận.';
    if (error.status === 403) return 'Bạn không còn quyền tra biên nhận tại trạm này.';
  }
  return 'Chưa thể đối chiếu hết biên nhận. Không thu lại tiền. Hãy kiểm tra kết nối và thử lại.';
}

export function CollectionReference({ receipt }: { receipt: MatchedCollection }) {
  return <View>
    <Text style={styles.title}>Mã khoản thu</Text>
    <Text style={styles.message}>{receipt.collectionId}</Text>
    <Text style={styles.message}>Giờ thu {cashTime(receipt.collectedAt)} · Giờ Việt Nam</Text>
  </View>;
}

/** Only the pending count is available until the Courier explicitly verifies receipts. */
export function CourierCodRecovery({ service, courierId, station }: {
  service: CourierDeliveryAssignmentService; courierId: string; station: CourierSite;
}) {
  const [state, setState] = useState<Status>({ kind: 'idle' });
  const [refresh, setRefresh] = useState(0);
  const active = useRef<Inspection | null>(null);
  const inFlight = useRef<ReturnType<Pending['check']> | null>(null);
  const focused = useRef(true);
  const foreground = useRef(AppState.currentState === 'active' || AppState.currentState == null);

  useEffect(() => {
    function inspect() {
      if (!focused.current || !foreground.current || active.current) return;
      const scope: Inspection = { busy: false };
      active.current = scope;
      const readLocal = async () => {
        // An earlier check can still remove a matched original after blur.
        // Wait for it before offering a fresh list, without starting another request.
        if (inFlight.current) {
          setState({ kind: 'checking' });
          await inFlight.current.catch(() => undefined);
          if (active.current !== scope) return;
        }
        const pending = await service.pendingCod(courierId, station.id);
        if (active.current !== scope) return;
        scope.pending = pending;
        setState(pending.count > 0 ? { kind: 'ready', pending } : { kind: 'idle' });
      };
      void readLocal().catch(error => {
        if (active.current === scope) setState({ kind: 'error', message: error instanceof CourierApiError
          ? explain(error) : 'Không đọc được lệnh thu hộ trên thiết bị. Giữ nguyên dữ liệu và không thu lại.' });
      });
    }
    function hide() {
      active.current = null;
      setState({ kind: 'idle' });
    }
    const subscription = AppState.addEventListener('change', next => {
      foreground.current = next === 'active';
      if (foreground.current) inspect();
      else hide();
    });
    const blur = AppState.addEventListener('blur', () => { focused.current = false; hide(); });
    const focus = AppState.addEventListener('focus', () => { focused.current = true; inspect(); });
    hide();
    inspect();
    return () => { active.current = null; subscription.remove(); blur.remove(); focus.remove(); };
  }, [service, courierId, station.id, refresh]);

  async function check(pending: Pending) {
    const scope = active.current;
    if (!scope || scope.busy || scope.pending !== pending || inFlight.current) return;
    scope.busy = true;
    setState({ kind: 'checking' });
    try {
      inFlight.current = pending.check(() => active.current === scope);
      const { receipts, unresolved, next } = await inFlight.current;
      if (active.current !== scope) return;
      if (next) {
        scope.busy = false;
        scope.pending = next;
        setState({ kind: 'paused', pending: next, receipts, unresolved });
      } else if (unresolved === 0) setState({ kind: 'matched', receipts });
      else setState({ kind: 'error', receipts, message: receipts.length
        ? `Đã khớp ${receipts.length} biên nhận. Còn ${unresolved} lệnh chưa rõ kết quả. Không thu lại tiền.`
        : 'Chưa xác minh được biên nhận. Giữ nguyên lệnh và không thu lại tiền.' });
    } catch (error) {
      if (active.current === scope) setState({ kind: 'error', message: explain(error) });
    } finally {
      inFlight.current = null;
    }
  }

  if (state.kind === 'idle') return null;
  const action = state.kind === 'ready' ? 'Đối chiếu biên nhận'
    : state.kind === 'paused' ? `Đối chiếu ${state.pending.count} lệnh còn lại`
      : state.kind === 'error' ? 'Đọc lại lệnh còn chờ' : null;
  return <View style={styles.section} testID={state.kind === 'matched' ? 'courier-cod-recovered' : undefined}>
    <Text style={styles.title} accessibilityRole="header">Thu hộ · {station.name}</Text>
    <Text style={styles.message} accessibilityLiveRegion="polite">
      {statusMessage(state)}
    </Text>
    {'receipts' in state && state.receipts?.map(receipt =>
      <CollectionReference key={receipt.collectionId} receipt={receipt} />)}
    {action && <Pressable accessibilityRole="button" accessibilityLabel={action + ' tại ' + station.name}
      style={styles.action} onPress={() => {
        if (state.kind === 'ready' || state.kind === 'paused') void check(state.pending);
        else setRefresh(value => value + 1);
      }}>
      <Text style={styles.title}>{action}</Text>
    </Pressable>}
  </View>;
}

const styles = StyleSheet.create({
  section: { borderLeftWidth: 3, borderLeftColor: courierTheme.colors.accent, backgroundColor: courierTheme.colors.canvas,
    borderRadius: 6, paddingHorizontal: 12, paddingVertical: 10, gap: 5 },
  title: { color: courierTheme.colors.action, fontFamily: 'BeVietnamPro', fontSize: 15, fontWeight: '700' },
  message: { color: courierTheme.colors.ink, fontFamily: 'BeVietnamPro', fontSize: 14, lineHeight: 21 },
  action: { minHeight: courierTheme.minimumTouchSize, justifyContent: 'center' },
});
