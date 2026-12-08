import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { CourierApiError } from '../../platform/api/courierNativeApi';
import type { CourierIncidentTrip } from './courierIncidentContexts';
import type { PendingCourierIncident } from '../../platform/secure-storage/courierIncidentStorage';
import type { CourierIncidentService } from './courierIncidentService';
import { incidentReason, type CourierIncidentHistory, type CourierIncidentResult, type CourierIncidentType } from './courierLinehaulIncidents';

const types: [CourierIncidentType, string][] = [['DELAY', 'Báo trễ'], ['INCIDENT', 'Báo sự cố'], ['ROUTE_CHANGE_REQUEST', 'Đề nghị đổi hành trình']];
const resourceDenied = (failure: unknown) => failure instanceof CourierApiError && [401, 403, 404].includes(failure.status);
function message(failure: unknown): string {
  if (failure instanceof CourierApiError) {
    if ([401, 403, 404].includes(failure.status)) return 'Phiên, quyền hoặc phân công đã thay đổi. Không thể đọc hay gửi báo cáo cho chuyến này.';
    if (failure.status === 409) return 'Yêu cầu gốc hoặc trạng thái chuyến có xung đột. Giữ nguyên yêu cầu và kiểm tra lại kết quả.';
    if (failure.status === 412) return 'Phiên bản chuyến hoặc phân công đã thay đổi. Giữ nguyên yêu cầu gốc để khôi phục.';
  }
  if (failure instanceof Error) {
    if (failure.message === 'INCIDENT_PENDING_OTHER_CONTEXT') return 'Có báo cáo chưa rõ kết quả thuộc tài khoản, máy chủ hoặc phân công khác. Trở về đúng ngữ cảnh để khôi phục; chưa gửi báo cáo mới.';
    if (failure.message.includes('SECURE_STORAGE')) return 'Chưa thể lưu an toàn báo cáo trên thiết bị. Không gửi yêu cầu mới; hãy thử lại khi bộ nhớ an toàn sẵn sàng.';
    if (failure.message === 'INCIDENT_PENDING_CORRUPT') return 'Không đọc được yêu cầu đã lưu an toàn. Chưa thể gửi báo cáo mới.';
  }
  return 'Chưa thể xác minh nguồn báo cáo. Hãy kiểm tra lại; yêu cầu đã gửi được giữ nguyên để khôi phục.';
}
export function CourierIncidentPanel({ service, trip, disabled = false }: {
  service: CourierIncidentService; trip: CourierIncidentTrip; disabled?: boolean;
}) {
  return <IncidentState key={JSON.stringify([trip.id, trip.assignment.id, trip.assignment.version])} service={service} trip={trip} disabled={disabled}/>;
}
function IncidentState({ service, trip, disabled }: { service: CourierIncidentService; trip: CourierIncidentTrip; disabled: boolean }) {
  const [page, setPage] = useState<CourierIncidentHistory | null>(null);
  const [pending, setPending] = useState<PendingCourierIncident | null>(null);
  const [type, setType] = useState<CourierIncidentType | null>(null), [reason, setReason] = useState('');
  const [busy, setBusy] = useState(true), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [pendingUnavailable, setPendingUnavailable] = useState(true), [denied, setDenied] = useState(false);
  const live = useRef(false), running = useRef(false), generation = useRef(0);
  const refresh = useCallback(async () => {
    const request = ++generation.current; setBusy(true); setError('');
    const outcomes = await Promise.allSettled([service.history(trip), service.pending(trip)]);
    if (!live.current || request !== generation.current) return;
    const [history, original] = outcomes;
    setPage(history.status === 'fulfilled' ? history.value : null);
    setPending(original.status === 'fulfilled' ? original.value : null);
    setPendingUnavailable(original.status !== 'fulfilled');
    const failure = history.status === 'rejected' ? history.reason : original.status === 'rejected' ? original.reason : null;
    const noAccess = resourceDenied(failure);
    setDenied(noAccess);
    if (failure) { setError(message(failure)); if (noAccess) { setPage(null); setPending(null); setReason(''); setType(null); setNotice(''); } }
    setBusy(false);
  }, [service, trip]);
  const invalidate = useCallback(() => { live.current = false; generation.current++; }, []);
  useEffect(() => {
    live.current = true;
    void Promise.resolve().then(() => { if (live.current) return refresh(); });
    return invalidate;
  }, [refresh, invalidate]);
  async function run(action: () => Promise<CourierIncidentResult>) {
    if (running.current || disabled) return;
    running.current = true; setBusy(true); setError(''); setNotice('');
    const request = generation.current;
    try {
      const result = await action();
      if (!live.current || request !== generation.current) return;
      setReason(''); setType(null);
      setNotice(`Đã ghi nhận báo cáo ${result.report.reportId} lúc ${result.report.reportedAt}. Chưa có thời hạn hoặc xác nhận xử lý được cấu hình.`);
      try {
        const current = await service.history(trip);
        if (live.current && request === generation.current) setPage(current);
      } catch (failure) {
        if (live.current && request === generation.current) {
          setPage(null); setError(message(failure)); setNotice('');
          if (resourceDenied(failure)) { setDenied(true); setPending(null); setReason(''); setType(null); }
        }
      }
    } catch (failure) {
      if (!live.current || request !== generation.current) return;
      setError(message(failure));
      if (resourceDenied(failure)) {
        setPage(null); setPending(null); setReason(''); setType(null); setDenied(true);
      }
    } finally {
      running.current = false;
      if (live.current && request === generation.current) {
        // Re-read the saved intent; this never repeats a write.
        try {
          const original = await service.pending(trip);
          if (live.current && request === generation.current) { setPending(original); setPendingUnavailable(false); }
        } catch (failure) {
          if (live.current && request === generation.current) {
            setPending(null); setPendingUnavailable(true); setError(message(failure));
            if (resourceDenied(failure)) { setDenied(true); setPage(null); setReason(''); setType(null); setNotice(''); }
          }
        }
        if (live.current && request === generation.current) setBusy(false);
      }
    }
  }
  const blocked = busy || disabled || denied;
  return <View style={styles.section} testID="courier-linehaul-incidents">
    <Text accessibilityRole="header" style={styles.title}>Báo trễ và sự cố</Text>
    <Text style={styles.text}>Đây là khai báo của Driver gắn với chuyến hiện hành. Đề nghị đổi hành trình chưa thay đổi tuyến; báo cáo không xác nhận đã xử lý sự cố.</Text>
    <Pressable accessibilityRole="button" disabled={busy || disabled} style={styles.button} onPress={() => void refresh()}><Text style={styles.action}>Làm mới báo cáo chuyến</Text></Pressable>
    {busy && <ActivityIndicator testID="incident-loading"/>}
    {error ? <Text accessibilityRole="alert" style={styles.error}>{error}</Text> : null}
    {notice ? <Text accessibilityLiveRegion="polite" style={styles.text}>{notice}</Text> : null}
    {pending && !denied ? <View>
      <Text style={styles.text}>Có báo cáo cần kiểm tra kết quả. Yêu cầu gốc được giữ nguyên.</Text>
      <Pressable accessibilityRole="button" disabled={blocked} style={styles.button} onPress={() => void run(() => service.reconcile(trip))}><Text style={styles.action}>Kiểm tra kết quả báo cáo đã lưu</Text></Pressable>
      <Pressable accessibilityRole="button" disabled={blocked} style={styles.button} onPress={() => void run(() => service.retry(trip))}><Text style={styles.action}>Gửi lại đúng báo cáo đã lưu</Text></Pressable>
    </View> : null}
    {page && !denied ? <>
      <Text style={styles.title}>Lịch sử khai báo của bạn</Text>
      {page.items.length === 0 ? <Text testID="incident-history-empty" style={styles.text}>Chưa có khai báo cho phân công hiện hành.</Text> : page.items.map(report => <View key={report.reportId} style={styles.record}>
        <Text style={styles.text}>{types.find(([code]) => code === report.type)![1]} · {report.reportedAt}</Text>
        <Text style={styles.text}>{report.reason}</Text>
        <Text selectable style={styles.text}>Mã báo cáo: {report.reportId}</Text>
        <Text style={styles.text}>Driver đã khai báo; chưa cấu hình thời hạn hoặc xác nhận xử lý.</Text>
      </View>)}
      {page.nextAfterSequence !== null && <Pressable accessibilityRole="button" disabled={blocked} style={styles.button} onPress={() => {
        if (running.current) return; running.current = true; setBusy(true);
        const request = generation.current;
        void service.history(trip, { afterSequence: page.nextAfterSequence!, limit: 25 }).then(next => {
          if (!live.current || request !== generation.current) return;
          if (next.items.some(item => page.items.some(prior => prior.reportId === item.reportId))) throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
          setPage({ ...next, items: [...page.items, ...next.items] });
        }).catch(failure => {
          if (live.current && request === generation.current) {
            setPage(null); setError(message(failure));
            if (resourceDenied(failure)) {
              setDenied(true); setReason(''); setType(null); setPending(null); setNotice('');
            }
          }
        }).finally(() => { running.current = false; if (live.current && request === generation.current) setBusy(false); });
      }}><Text style={styles.action}>Xem thêm khai báo</Text></Pressable>}
      {!pending && !pendingUnavailable && trip.state !== 'RECEIVED' ? <>
        <Text style={styles.text}>Loại khai báo</Text>
        <View accessibilityRole="radiogroup">{types.map(([code, label]) => <Pressable key={code} accessibilityRole="radio" accessibilityState={{ checked: type === code, disabled: blocked }} disabled={blocked} style={styles.button} onPress={() => setType(code)}><Text style={styles.action}>{type === code ? '● ' : '○ '}{label}</Text></Pressable>)}</View>
        <TextInput testID="incident-reason" accessibilityLabel="Lý do khai báo" value={reason} onChangeText={setReason} editable={!blocked} maxLength={2000} autoComplete="off" autoCorrect={false} style={styles.input}/>
        <Text style={styles.text}>Nhập rõ lý do, tối đa 1000 ký tự; không có ký tự điều khiển.</Text>
        {reason.length > 0 && !incidentReason(reason.trim()) ? <Text testID="incident-reason-error" accessibilityRole="alert" style={styles.error}>Lý do cần từ 1 đến 1000 ký tự và không có ký tự điều khiển.</Text> : null}
        <Pressable testID="incident-submit" accessibilityRole="button" accessibilityState={{ disabled: blocked || !type || !incidentReason(reason.trim()) }} disabled={blocked || !type || !incidentReason(reason.trim())} style={styles.button} onPress={() => { if (type && incidentReason(reason.trim())) void run(() => service.report(trip, type, reason.trim())); }}><Text style={styles.action}>Gửi khai báo</Text></Pressable>
      </> : null}
      {trip.state === 'RECEIVED' ? <Text style={styles.text}>Chuyến đã nhận xong; chỉ đọc lịch sử khai báo.</Text> : null}
    </> : null}
  </View>;
}
const styles = StyleSheet.create({ section: { borderTopWidth: 1, borderTopColor: '#d9e0e6', paddingTop: 12, gap: 10 }, title: { color: '#12263a', fontSize: 15, fontWeight: '700' }, text: { color: '#344a60', fontSize: 13, lineHeight: 20 }, button: { minHeight: 44, justifyContent: 'center', paddingVertical: 10 }, action: { color: '#0f52ba', fontSize: 14, fontWeight: '600' }, input: { minHeight: 44, borderWidth: 1, borderColor: '#a4b2bf', borderRadius: 6, padding: 10, color: '#12263a' }, record: { borderBottomWidth: 1, borderBottomColor: '#edf1f5', paddingVertical: 8, gap: 5 }, error: { color: '#8a1c17', fontSize: 13, lineHeight: 20 } });
