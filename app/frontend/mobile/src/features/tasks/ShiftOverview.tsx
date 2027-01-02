import React, { useCallback, useEffect, useRef, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { CourierIcon, type CourierIconName } from '../../components/CourierVisuals';
import { courierTheme } from '../../components/courierTheme';
import type { CourierSite, CourierSubject } from '../../platform/api/courierNativeApi';
import { useCourierFocus } from '../../platform/useCourierFocus';
import { courierScopeKey, type CourierAuthSessionManager } from '../auth/courierAuthSession';
import type { CourierPickupService } from '../pickup/courierPickupService';
import type { CourierDeliveryAssignmentService } from '../delivery/courierDeliveryAssignmentService';

type Props = {
  appFocused: () => boolean;
  subject: CourierSubject | null; sites: CourierSite[]; session: CourierAuthSessionManager;
  pickup?: CourierPickupService; assignments?: CourierDeliveryAssignmentService;
  take?: () => void; deliver?: () => void; handback?: () => void; fund?: () => void;
  handover?: () => void; trips?: () => void;
};
type Page = { items: readonly { parcelCount: number }[]; nextAfter: string | null };
function summary(page: Page) {
  const counts = page.items.length + ' nhiệm vụ · ' + page.items.reduce((n, item) => n + item.parcelCount, 0) + ' kiện';
  return page.nextAfter ? 'Trang đầu có ' + counts + ' · Còn trang sau' : counts;
}

export function ShiftOverview({ appFocused, subject, sites, session, pickup, assignments, take, deliver, handback, fund, trips, handover }: Props) {
  const [counts, setCounts] = useState<{ pickup?: string; delivery?: string }>({});
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const scope = courierScopeKey({ subject, sites });
  const turn = useRef(0);
  const invalidate = useCallback(() => { turn.current++; }, []);
  const hide = useCallback(() => { invalidate(); setCounts({}); setBusy(false); }, [invalidate]);
  const focused = useCourierFocus(hide);
  const refresh = useCallback(async (context = false) => {
    if (!appFocused() || !focused()) return;
    const current = ++turn.current;
    setBusy(true);
    setError('');
    setCounts({});
    try {
      if (context) await session.reloadContext();
      // A scope change mounts a new overview which owns the next read.
      if (turn.current !== current || !focused() || courierScopeKey(session.getSnapshot()) !== scope) return;
      const unavailable = () => 'Chưa tải được danh sách';
      const [takeSummary, deliveries] = await Promise.all([
        pickup?.list().then(summary, unavailable), assignments?.list({ limit: 25 }).then(summary, unavailable),
      ]);
      if (turn.current === current && focused()) setCounts({ pickup: takeSummary, delivery: deliveries });
    } catch {
      if (turn.current === current) setError('Không thể xác minh quyền hiện tại. Hãy làm mới để kiểm tra lại.');
    } finally {
      if (turn.current === current) setBusy(false);
    }
  }, [session, pickup, assignments, focused, appFocused, scope]);
  useEffect(() => {
    void Promise.resolve().then(() => refresh());
    return invalidate;
  }, [refresh, invalidate]);

  const actions: [CourierIconName, string, string | undefined, (() => void) | undefined][] = [
    ['box', 'Lấy hàng', counts.pickup, take], ['truck', 'Giao hàng', counts.delivery, deliver],
    ['refresh', 'Trả về trạm', 'Kiểm tra bàn giao và biên nhận', handback],
    ['box', 'Bàn giao đường dài', 'Đối chiếu bảng kê và niêm phong', handover],
    ['truck', 'Chuyến liên trạm', 'Vận chuyển và báo sự cố', trips],
    ['money', 'Nộp quỹ', 'Khoản thu hộ và biên nhận', fund],
  ];
  return <ScrollView contentContainerStyle={styles.page}>
    <View style={styles.row}>
      <View style={styles.main}>
        <Text accessibilityRole="header" style={styles.title}>{subject?.displayName}</Text>
        <Text style={styles.caption}>{sites.map(item => item.name).join(' · ')}</Text>
      </View>
      <Pressable accessibilityRole="button" accessibilityLabel="Làm mới địa điểm và nhiệm vụ"
        testID="home-refresh-button" disabled={busy} accessibilityState={{ busy, disabled: busy }}
        onPress={() => void refresh(true)} style={styles.refresh}><CourierIcon name="refresh" /></Pressable>
    </View>
    {busy && <Text accessibilityLiveRegion="polite" style={styles.caption}>Đang kiểm tra phân công…</Text>}
    {error ? <Text accessibilityRole="alert" style={styles.caption}>{error}</Text> : <>
      <Text style={styles.heading} accessibilityRole="header">Việc cần làm</Text>
      {!actions.some(row => row[3]) && <Text style={styles.caption}>Chưa có tác vụ khả dụng tại điểm được phân công.</Text>}
      {actions.map(([icon, title, subtitle, onPress]) => onPress &&
        <Pressable key={title} onPress={onPress} accessibilityRole="button"
          accessibilityLabel={title} accessibilityHint={subtitle}
          style={({ pressed }) => [styles.card, pressed && styles.pressed]}>
          <View style={styles.glyph}><CourierIcon name={icon} /></View>
          <View style={styles.main}>
            <Text style={styles.label}>{title}</Text>
            {subtitle && <Text style={styles.caption}>{subtitle}</Text>}
          </View>
          <CourierIcon name="next" />
        </Pressable>)}
    </>}
  </ScrollView>;
}
const { colors } = courierTheme;
const styles = StyleSheet.create({
  page: { padding: 16, gap: 12 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 12 },
  main: { flex: 1, gap: 4 },
  title: { fontFamily: 'BeVietnamPro', fontSize: 26, fontWeight: '700', letterSpacing: -0.8, color: colors.ink },
  heading: { fontFamily: 'BeVietnamPro', fontSize: 19, fontWeight: '700', color: colors.ink, marginTop: 12 },
  label: { fontFamily: 'BeVietnamPro', fontSize: 16, fontWeight: '600', color: colors.ink },
  caption: { fontFamily: 'BeVietnamPro', fontSize: 13, lineHeight: 20, color: colors.muted },
  refresh: { minWidth: 48, minHeight: 48, alignItems: 'center', justifyContent: 'center' },
  card: { flexDirection: 'row', gap: 12, alignItems: 'center', backgroundColor: colors.surface,
    padding: 16, borderRadius: 16, borderWidth: 1, borderColor: colors.border },
  glyph: { backgroundColor: colors.canvas, borderRadius: 12, padding: 12 },
  pressed: { backgroundColor: colors.selected },
});
