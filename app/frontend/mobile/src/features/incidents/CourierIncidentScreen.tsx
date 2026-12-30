import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { CourierApiError, type CourierSite } from '../../platform/api/courierNativeApi';
import { CourierIncidentPanel } from './CourierIncidentPanel';
import { incidentTripFromContext, type CourierIncidentContextPage, type CourierIncidentTrip } from './courierIncidentContexts';
import type { CourierIncidentService } from './courierIncidentService';

interface Props { service: CourierIncidentService; sites: CourierSite[] }
export function CourierIncidentScreen(props: Props) {
  const [scope, setScope] = useState({ service: props.service, generation: 0 });
  if (scope.service !== props.service) setScope({ service: props.service, generation: scope.generation + 1 });
  return <IncidentTripsState key={scope.generation} {...props}/>;
}
function IncidentTripsState({ service, sites }: Props) {
  const [page, setPage] = useState<CourierIncidentContextPage | null>(null);
  const [selected, setSelected] = useState<CourierIncidentTrip | null>(null);
  const [loading, setLoading] = useState(true), [error, setError] = useState('');
  const live = useRef(true), generation = useRef(0), running = useRef(false);
  const load = useCallback(async (after?: string) => {
    if (running.current) return;
    running.current = true; const request = ++generation.current;
    setLoading(true); setSelected(null); setError(''); if (!after) setPage(null);
    try {
      const next = await service.listContexts({ limit: 25, ...(after ? { after } : {}) });
      if (!live.current || request !== generation.current) return;
      setPage(previous => {
        if (!after || !previous) return next;
        return { ...next, items: [...previous.items, ...next.items] };
      });
    } catch (failure) {
      if (!live.current || request !== generation.current) return;
      setPage(null); setSelected(null);
      setError(failure instanceof CourierApiError && [401, 403, 404].includes(failure.status)
        ? 'Phiên, quyền hoặc phân công đã thay đổi. Không thể đọc chuyến để báo cáo.'
        : 'Chưa thể xác minh nguồn chuyến để báo cáo. Hãy làm mới khi kết nối sẵn sàng.');
    } finally {
      running.current = false;
      if (live.current && request === generation.current) setLoading(false);
    }
  }, [service]);
  const invalidate = useCallback(() => { live.current = false; generation.current++; }, []);
  useEffect(() => {
    live.current = true;
    void Promise.resolve().then(() => { if (live.current) return load(); });
    return invalidate;
  }, [load, invalidate]);
  const siteName = (id: string) => sites.find(site => site.id === id)?.name ?? id;
  return <ScrollView contentContainerStyle={styles.container}>
    <Text accessibilityRole="header" style={styles.title}>Chuyến để báo trễ và sự cố</Text>
    <Text style={styles.text}>Chọn chuyến được máy chủ cho phép báo cáo. Khai báo không thực hiện bàn giao, khởi hành hoặc nhận hàng.</Text>
    <Pressable testID="incident-context-refresh" accessibilityRole="button" disabled={loading} style={styles.button} onPress={() => void load()}>
      <Text style={styles.action}>Làm mới chuyến báo cáo</Text>
    </Pressable>
    {loading ? <ActivityIndicator testID="incident-context-loading"/> : null}
    {error ? <Text testID="incident-context-error" accessibilityRole="alert" style={styles.error}>{error}</Text> : null}
    {page?.items.length === 0 ? <Text testID="incident-context-empty" style={styles.text}>Chưa có chuyến được phép báo cáo cho phân công hiện hành.</Text> : null}
    {page?.items.map(context => <Pressable key={context.tripId} testID={`incident-trip-${context.tripId}`}
      accessibilityRole="button" accessibilityState={{ selected: selected?.id === context.tripId }} disabled={loading}
      style={styles.trip} onPress={() => setSelected(incidentTripFromContext(context))}>
      <Text style={styles.action}>{context.tripCode}</Text>
      <Text style={styles.text}>{siteName(context.originSiteId)} → {siteName(context.destinationSiteId)} · {context.lifecycleState}</Text>
    </Pressable>)}
    {page?.nextAfter ? <Pressable testID="incident-context-more" accessibilityRole="button" disabled={loading}
      style={styles.button} onPress={() => void load(page.nextAfter!)}><Text style={styles.action}>Xem thêm chuyến báo cáo</Text></Pressable> : null}
    {selected ? <View>
      <Text style={styles.title}>{selected.code}</Text>
      <Text testID="incident-context-state" style={styles.text}>Trạng thái: {selected.state}</Text>
      <Text selectable style={styles.text}>Manifest: {selected.manifestId} · Seal: {selected.seal.id}</Text>
      <CourierIncidentPanel service={service} trip={selected} disabled={loading}/>
    </View> : null}
  </ScrollView>;
}
const styles = StyleSheet.create({ container: { padding: 16, gap: 12 }, title: { fontFamily: 'BeVietnamPro', fontSize: 17, fontWeight: '700', color: '#161616' },
  text: { fontFamily: 'BeVietnamPro', fontSize: 13, lineHeight: 20, color: '#5D6258' }, button: { minHeight: 48, justifyContent: 'center', paddingVertical: 10 },
  action: { fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600', color: '#161616' }, trip: { minHeight: 48, paddingVertical: 12, gap: 6, borderBottomWidth: 1, borderBottomColor: '#DCDED5' },
  error: { fontFamily: 'BeVietnamPro', fontSize: 13, lineHeight: 20, color: '#8a1c17' } });
