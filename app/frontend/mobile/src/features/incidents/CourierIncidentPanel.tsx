import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ActivityIndicator, Pressable, StyleSheet, Text, TextInput, View } from 'react-native';
import { CourierApiError } from '../../platform/api/courierNativeApi';
import type { CourierIncidentTrip } from './courierIncidentContexts';
import type { PendingCourierIncident } from '../../platform/secure-storage/courierIncidentStorage';
import { CourierIncidentOriginalUnknown, type CourierIncidentService } from './courierIncidentService';
import { incidentReason, type CourierIncidentType } from './courierLinehaulIncidents';
import type { CourierIncidentReadHistory, CourierIncidentReadResult, CourierIncidentReport2, CourierIncidentOwnHandling } from './courierIncidentHandling';

const types: [CourierIncidentType, string][] = [['DELAY', 'Báo trễ'], ['INCIDENT', 'Báo sự cố'], ['ROUTE_CHANGE_REQUEST', 'Đề nghị đổi hành trình']];
const resourceDenied = (failure: unknown) => failure instanceof CourierApiError
  && !(failure instanceof CourierIncidentOriginalUnknown) && [401, 403, 404].includes(failure.status);
function message(failure: unknown): string {
  if (failure instanceof CourierIncidentOriginalUnknown) return 'Chưa tìm thấy kết quả yêu cầu gốc. Phân công và lịch sử hiện hành đã được kiểm tra; yêu cầu vẫn được giữ nguyên. Bạn có thể gửi lại đúng yêu cầu đã lưu.';
  if (failure instanceof CourierApiError) {
    if ([401, 403, 404].includes(failure.status)) return 'Phiên, quyền hoặc phân công đã thay đổi. Không thể đọc hay gửi báo cáo cho chuyến này.';
    if (failure.status === 409) return 'Yêu cầu gốc hoặc trạng thái chuyến có xung đột. Giữ nguyên yêu cầu và kiểm tra lại kết quả.';
    if (failure.status === 412) return 'Phiên bản chuyến hoặc phân công đã thay đổi. Giữ nguyên yêu cầu gốc để khôi phục.';
  }
  if (failure instanceof Error) {
    if (failure.message === 'INCIDENT_PENDING_CHANGED') return 'Báo cáo đang chờ đã thay đổi. Hãy làm mới báo cáo chuyến để kiểm tra lại.';
    if (failure.message === 'INCIDENT_PENDING_OTHER_CONTEXT') return 'Có báo cáo chưa rõ kết quả thuộc tài khoản, máy chủ hoặc phân công khác. Trở về đúng ngữ cảnh để khôi phục; chưa gửi báo cáo mới.';
    if (failure.message.includes('SECURE_STORAGE')) return 'Chưa thể lưu an toàn báo cáo trên thiết bị. Không gửi yêu cầu mới; hãy thử lại khi bộ nhớ an toàn sẵn sàng.';
    if (failure.message === 'INCIDENT_PENDING_CORRUPT') return 'Không đọc được yêu cầu đã lưu an toàn. Chưa thể gửi báo cáo mới.';
    if (failure.message === 'INCIDENT_PENDING_VERSION_MISMATCH') return 'Yêu cầu đã lưu thuộc chế độ báo cáo khác. Chỉ kiểm tra kết quả; chưa thể gửi lại hoặc tạo báo cáo mới.';
  }
  return 'Chưa thể xác minh báo cáo. Hãy làm mới báo cáo chuyến để kiểm tra lại.';
}
export function CourierIncidentPanel({ service, trip, disabled = false }: {
  service: CourierIncidentService; trip: CourierIncidentTrip; disabled?: boolean;
}) {
  return <IncidentState key={JSON.stringify([trip.id, trip.assignment.id, trip.assignment.version])} service={service} trip={trip} disabled={disabled}/>;
}
function IncidentState({ service, trip, disabled }: { service: CourierIncidentService; trip: CourierIncidentTrip; disabled: boolean }) {
  const [page, setPage] = useState<CourierIncidentReadHistory | null>(null);
  const [pending, setPending] = useState<PendingCourierIncident | null>(null);
  const [type, setType] = useState<CourierIncidentType | null>(null), [reason, setReason] = useState('');
  const [busy, setBusy] = useState(true), [error, setError] = useState(''), [notice, setNotice] = useState('');
  const [pendingUnavailable, setPendingUnavailable] = useState(true), [denied, setDenied] = useState(false);
  const live = useRef(false), running = useRef(false), generation = useRef(0);
  const refresh = useCallback(async () => {
    const request = ++generation.current; setBusy(true); setError(''); setNotice('');
    const outcomes = await Promise.allSettled([service.history(trip), service.pending(trip)]);
    if (!live.current || request !== generation.current) return;
    const [history, original] = outcomes;
    setPage(history.status === 'fulfilled' ? history.value : null);
    setPending(original.status === 'fulfilled' ? original.value : null);
    setPendingUnavailable(original.status !== 'fulfilled');
    const failure = history.status === 'rejected' ? history.reason : original.status === 'rejected' ? original.reason : null;
    const noAccess = history.status === 'rejected' || resourceDenied(failure);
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
  async function run(action: () => Promise<CourierIncidentReadResult>, recovering = false) {
    if (running.current || disabled) return;
    running.current = true; setBusy(true); setError(''); setNotice('');
    const request = generation.current;
    try {
      const result = await action();
      if (!live.current || request !== generation.current) return;
      setReason(''); setType(null);
      setNotice(`Đã ghi nhận báo cáo ${result.report.reportId} lúc ${result.report.reportedAt}.${result.report.handlingPolicyStatus === 'NOT_CONFIGURED' ? ' Chưa có thời hạn hoặc xác nhận xử lý được cấu hình.' : ''}`);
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
      const readOnly = pending && (trip.state === 'RECEIVED' || !service.canRetry(pending));
      setError(readOnly && failure instanceof CourierIncidentOriginalUnknown
        ? 'Chưa tìm thấy kết quả yêu cầu gốc. Bạn chỉ có thể kiểm tra lại kết quả.' : message(failure));
      if (resourceDenied(failure) || recovering && !(failure instanceof CourierIncidentOriginalUnknown)) {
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
    <Text style={styles.text}>Khai báo gắn với chuyến hiện hành. Gửi đề nghị đổi hành trình không tự thay đổi tuyến.</Text>
    <Pressable accessibilityRole="button" disabled={busy || disabled} style={styles.button} onPress={() => void refresh()}><Text style={styles.action}>Làm mới báo cáo chuyến</Text></Pressable>
    {busy && <ActivityIndicator testID="incident-loading"/>}
    {error ? <Text accessibilityRole="alert" style={styles.error}>{error}</Text> : null}
    {notice ? <Text accessibilityLiveRegion="polite" style={styles.text}>{notice}</Text> : null}
    {page && pending && !denied ? <View>
      <Text style={styles.text}>Có báo cáo cần kiểm tra kết quả · {types.find(([code]) => code === pending.input.type)?.[1]} · Phiên bản chuyến {pending.tripVersion}</Text>
      <Pressable accessibilityRole="button" disabled={blocked} style={styles.button} onPress={() => void run(() => service.reconcile(trip, pending), true)}><Text style={styles.action}>Kiểm tra kết quả báo cáo đã lưu</Text></Pressable>
      {!service.canRetry(pending) ? <Text style={styles.text}>Yêu cầu đã lưu thuộc chế độ báo cáo khác. Có thể kiểm tra kết quả, chưa thể gửi lại hay tạo báo cáo mới.</Text> : null}
      <Pressable accessibilityRole="button" disabled={blocked || trip.state === 'RECEIVED' || !service.canRetry(pending)} style={styles.button} onPress={() => void run(() => service.retry(trip, pending), true)}><Text style={styles.action}>Gửi lại đúng báo cáo đã lưu</Text></Pressable>
    </View> : null}
    {page && !denied ? <>
      <Text style={styles.title}>Lịch sử khai báo của bạn</Text>
      {page.items.length === 0 ? <Text testID="incident-history-empty" style={styles.text}>Chưa có khai báo cho phân công hiện hành.</Text> : page.items.map(report => <View key={report.reportId} style={styles.record}>
        <Text style={styles.text}>{types.find(([code]) => code === report.type)![1]} · {report.reportedAt}</Text>
        <Text style={styles.text}>{report.reason}</Text>
        <Text selectable style={styles.text}>Mã báo cáo: {report.reportId}</Text>
        {report.schemaVersion === 'LINEHAUL_INCIDENT_REPORT_2' && report.handlingPolicyStatus === 'CONFIGURED'
          ? <HandlingRead key={report.handlingAtReport.caseId} service={service} trip={trip} report={report} disabled={blocked}
            onDenied={failure => { generation.current++; setBusy(false); setDenied(true); setPage(null); setPending(null); setReason(''); setType(null); setNotice(''); setError(message(failure)); }}/>
          : <Text style={styles.text}>Driver đã khai báo; chưa cấu hình thời hạn hoặc xác nhận xử lý.</Text>}
      </View>)}
      {page.nextAfterSequence !== null && <Pressable accessibilityRole="button" disabled={blocked} style={styles.button} onPress={() => {
        if (running.current) return; running.current = true; setBusy(true);
        const request = generation.current;
        void service.history(trip, { afterSequence: page.nextAfterSequence!, limit: 25 }).then(next => {
          if (!live.current || request !== generation.current) return;
          if (next.items.some(item => page.items.some(prior => prior.reportId === item.reportId))) throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
          if (next.schemaVersion !== page.schemaVersion) throw new CourierApiError({ status: 502, code: 'INVALID_RESPONSE' });
          if (next.schemaVersion === 'LINEHAUL_INCIDENT_HISTORY_2' && page.schemaVersion === 'LINEHAUL_INCIDENT_HISTORY_2') setPage({ ...next, items: [...page.items, ...next.items] });
          else if (next.schemaVersion === 'LINEHAUL_INCIDENT_HISTORY_1' && page.schemaVersion === 'LINEHAUL_INCIDENT_HISTORY_1') setPage({ ...next, items: [...page.items, ...next.items] });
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
function HandlingRead({ service, trip, report, disabled, onDenied }: {
  service: CourierIncidentService; trip: CourierIncidentTrip; report: CourierIncidentReport2;
  disabled: boolean; onDenied: (failure: unknown) => void;
}) {
  const [current, setCurrent] = useState<CourierIncidentOwnHandling | null>(null);
  const [busy, setBusy] = useState(false), [error, setError] = useState('');
  const live = useRef(false), running = useRef(false);
  const lastVerified = useRef<CourierIncidentOwnHandling | undefined>(undefined);
  useEffect(() => { live.current = true; return () => { live.current = false; }; }, []);
  if (report.handlingPolicyStatus !== 'CONFIGURED') return null;
  const snapshot = report.handlingAtReport;
  const names = { NEW: 'Chờ tiếp nhận', ACKNOWLEDGED: 'Đã tiếp nhận xử lý', ESCALATED: 'Đã chuyển điều phối', RESOLVED: 'Đã hoàn tất xử lý báo cáo' };
  async function read() {
    if (running.current || disabled) return;
    running.current = true; setBusy(true); setError('');
    try { const value = await service.handling(trip, report, lastVerified.current); if (live.current) { lastVerified.current = value; setCurrent(value); } }
    catch (failure) {
      if (live.current) { setCurrent(null); if (resourceDenied(failure)) onDenied(failure); else setError(message(failure)); }
    } finally { running.current = false; if (live.current) setBusy(false); }
  }
  return <View testID={`incident-handling-${report.reportId}`}>
    <Text style={styles.text}>Thời hạn ghi nhận cùng báo cáo:</Text>
    <Text style={styles.text}>Tiếp nhận xử lý (UTC): {snapshot.ackDueAt}</Text>
    <Text style={styles.text}>Hoàn tất xử lý (UTC): {snapshot.resolutionDueAt}</Text>
    <Pressable accessibilityRole="button" disabled={disabled || busy} style={styles.button} onPress={() => void read()}>
      <Text style={styles.action}>{current ? 'Làm mới trạng thái xử lý' : 'Xem trạng thái xử lý'}</Text>
    </Pressable>
    {busy ? <ActivityIndicator/> : null}
    {error ? <Text accessibilityRole="alert" style={styles.error}>{error}</Text> : null}
    {current ? <View>
      <Text style={styles.text}>{names[current.state]}</Text>
      <Text style={styles.text}>Cập nhật từ nguồn (UTC): {current.updatedAt}</Text>
      {current.firstAcknowledgedAt ? <Text style={styles.text}>Tiếp nhận đầu tiên (UTC): {current.firstAcknowledgedAt}</Text> : null}
    </View> : null}
  </View>;
}
const styles = StyleSheet.create({ section: { borderTopWidth: 1, borderTopColor: '#DCDED5', paddingTop: 12, gap: 10 }, title: { color: '#161616', fontFamily: 'BeVietnamPro', fontSize: 15, fontWeight: '700' }, text: { color: '#5D6258', fontFamily: 'BeVietnamPro', fontSize: 13, lineHeight: 20 }, button: { minHeight: 48, justifyContent: 'center', paddingVertical: 10 }, action: { color: '#161616', fontFamily: 'BeVietnamPro', fontSize: 14, fontWeight: '600' }, input: { minHeight: 48, borderWidth: 1, borderColor: '#A5A99E', borderRadius: 6, padding: 10, color: '#161616' }, record: { borderBottomWidth: 1, borderBottomColor: '#DCDED5', paddingVertical: 8, gap: 5 }, error: { color: '#8a1c17', fontFamily: 'BeVietnamPro', fontSize: 13, lineHeight: 20 } });
