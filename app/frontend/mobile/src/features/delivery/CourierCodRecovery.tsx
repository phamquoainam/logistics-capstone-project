import React, { useEffect, useRef, useState } from 'react';
import { AppState, Pressable, StyleSheet, Text, View } from 'react-native';
import { courierTheme } from '../../components/courierTheme';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import type { CourierDeliveryAssignmentService } from './courierDeliveryAssignmentService';

type Pending = Awaited<ReturnType<CourierDeliveryAssignmentService['pendingCod']>>;
type Status = { kind: 'idle' } | { kind: 'ready'; pending: Pending } | { kind: 'checking' }
  | { kind: 'error'; message: string } | { kind: 'matched'; count: number };

function explain(error: unknown) {
  if (error instanceof CourierApiError) {
    if (error.status === 401) return 'Phiên đã thay đổi. Hãy đăng nhập lại để kiểm tra biên nhận.';
    if (error.status === 403) return 'Bạn không còn quyền tra biên nhận tại trạm này.';
    if (error.status === 404) return 'Chưa tìm thấy biên nhận. Giữ nguyên lệnh và không thu lại.';
  }
  return 'Chưa thể đối chiếu hết biên nhận. Không thu lại tiền. Hãy kiểm tra kết nối và thử lại.';
}

/** Displays only the pending count at this Station. Never resumes collection on mount or focus. */
export function CourierCodRecovery({ service, courierId, station }: {
  service: CourierDeliveryAssignmentService; courierId: string; station: CourierSite;
}) {
  const [state, setState] = useState<Status>({ kind: 'idle' });
  const [refresh, setRefresh] = useState(0);
  const active = useRef<{ busy: boolean } | null>(null);

  useEffect(() => {
    function inspect() {
      const scope = { busy: false };
      active.current = scope;
      setState({ kind: 'idle' });
      void service.pendingCod(courierId, station.id).then(pending => {
        if (active.current === scope && pending.count > 0) setState({ kind: 'ready', pending });
      }, error => {
        if (active.current === scope) setState({ kind: 'error', message: error instanceof CourierApiError
          ? explain(error) : 'Không đọc được lệnh thu hộ trên thiết bị. Giữ nguyên dữ liệu và không thu lại.' });
      });
    }
    if (AppState.currentState === 'active' || AppState.currentState == null) inspect();
    const subscription = AppState.addEventListener('change', next => {
      if (next === 'active') inspect();
      else {
        active.current = null;
        setState({ kind: 'idle' });
      }
    });
    return () => { active.current = null; subscription.remove(); };
  }, [service, courierId, station.id, refresh]);

  async function check(pending: Pending) {
    const scope = active.current;
    if (!scope || scope.busy) return;
    scope.busy = true;
    setState({ kind: 'checking' });
    try {
      const matched = await pending.check(() => active.current === scope);
      if (active.current !== scope) return;
      if (matched === pending.count) setState({ kind: 'matched', count: matched });
      else setState({ kind: 'error', message: matched
        ? `Đã khớp ${matched} biên nhận. Còn ${pending.count - matched} lệnh chưa rõ kết quả. Không thu lại tiền.`
        : 'Chưa tìm thấy biên nhận. Giữ nguyên lệnh và không thu lại.' });
    } catch (error) {
      if (active.current === scope) setState({ kind: 'error', message: explain(error) });
    }
  }

  if (state.kind === 'idle') return null;
  const action = state.kind === 'ready' ? 'Đối chiếu biên nhận' : state.kind === 'error' ? 'Đọc lại lệnh còn chờ' : null;
  return <View style={styles.section}>
    <Text style={styles.title} accessibilityRole="header">Thu hộ · {station.name}</Text>
    <Text style={styles.message} accessibilityLiveRegion="polite">
      {state.kind === 'ready' ? `Còn ${state.pending.count} lệnh chưa rõ kết quả. Chỉ tra biên nhận, không thu thêm tiền.`
        : state.kind === 'error' ? state.message
          : state.kind === 'checking' ? 'Đang đối chiếu biên nhận…'
            : `Đã khớp ${state.count} biên nhận thu hộ. Không thu lại tiền.`}
    </Text>
    {action && <Pressable accessibilityRole="button" accessibilityLabel={action + ' tại ' + station.name}
      style={styles.action} onPress={() => {
        if (state.kind === 'ready') void check(state.pending);
        else setRefresh(value => value + 1);
      }}>
      <Text style={styles.title}>{action}</Text>
    </Pressable>}
  </View>;
}

const styles = StyleSheet.create({
  section: { borderLeftWidth: 3, borderLeftColor: courierTheme.colors.brandOrange, backgroundColor: courierTheme.colors.canvas,
    borderRadius: 6, paddingHorizontal: 12, paddingVertical: 10, gap: 5 },
  title: { color: courierTheme.colors.action, fontSize: 15, fontWeight: '700' },
  message: { color: courierTheme.colors.ink, fontSize: 14, lineHeight: 21 },
  action: { minHeight: courierTheme.minimumTouchSize, justifyContent: 'center' },
});
